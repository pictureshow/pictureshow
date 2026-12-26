/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// TOUCH-16 and TOUCH-17: the player locked against touches, and double speed while the picture is held.
import {
    useEffect,
    useRef,
    useState,
    type MouseEvent,
    type PointerEvent,
} from "react";
import { tr } from "@pictureshow/core";
import { Icon } from "./icons";

const SHOWN_MS = 3000,
    UNLOCK_MS = 1000,
    HOLD_MS = 500,
    /** A finger that wanders this far isn't holding still. */
    STILL_PX = 12;

/** A screen that can be touched; a mouse alone has nothing to lock out. */
export const touchHere = () =>
    typeof matchMedia === "function" &&
    // Not shown: CSS media query.
    matchMedia("(any-pointer: coarse)").matches;

/** Stands over the whole player; every touch and key ends here. `asked` goes up when Back wants out. */
export function PlayerLock({
    asked,
    paused,
    quiet,
    unlock,
    gone,
}: {
    asked: number;
    paused: boolean;
    /** Locked since an earlier episode: the pill waits until it is asked for. */
    quiet: boolean;
    unlock: () => void;
    /** The finger that unlocked it is off the glass: until then it would press what has appeared under it. */
    gone: () => void;
}) {
    const [shown, setShown] = useState(!quiet),
        [pressed, setPressed] = useState(false),
        pill = useRef<HTMLButtonElement>(null),
        hiding = useRef<ReturnType<typeof setTimeout>>(undefined),
        holding = useRef<ReturnType<typeof setTimeout>>(undefined),
        touched = useRef(-Infinity),
        opened = useRef(false),
        [open, setOpen] = useState(false),
        act = useRef({ unlock, gone });
    act.current = { unlock, gone };
    const out = (held: boolean) => {
        if (opened.current) return;
        opened.current = true;
        setOpen(true);
        act.current.unlock();
        if (!held) act.current.gone();
    };
    const show = () => {
        setShown(true);
        clearTimeout(hiding.current);
        hiding.current = setTimeout(() => setShown(false), SHOWN_MS);
    };
    const release = () => {
        clearTimeout(holding.current);
        setPressed(false);
        // The click that a lifted finger may still send comes a moment later.
        if (opened.current) setTimeout(() => act.current.gone(), 350);
        else show();
    };
    useEffect(() => {
        if (asked || !quiet) show();
    }, [asked]);
    useEffect(() => {
        pill.current?.focus({ preventScroll: true });
        const key = (e: KeyboardEvent) => {
            if (
                opened.current ||
                e.metaKey ||
                e.ctrlKey ||
                e.altKey ||
                /^Media/.test(e.key)
            )
                return;
            show();
            if (e.target === pill.current && ["Enter", " "].includes(e.key))
                return;
            e.preventDefault();
            e.stopImmediatePropagation();
        };
        window.addEventListener("keydown", key, true);
        return () => {
            window.removeEventListener("keydown", key, true);
            clearTimeout(hiding.current);
            clearTimeout(holding.current);
        };
    }, []);
    return (
        <div
            className="player-lock"
            data-shown={!open && (shown || paused || pressed) ? "" : undefined}
            onClick={show}
            onContextMenu={(e) => e.preventDefault()}
        >
            <button
                ref={pill}
                data-pressed={pressed ? "" : undefined}
                onPointerDown={(e) => {
                    if (!e.isPrimary || e.button !== 0) return;
                    e.currentTarget.setPointerCapture(e.pointerId);
                    touched.current = performance.now();
                    clearTimeout(hiding.current);
                    clearTimeout(holding.current);
                    setPressed(true);
                    holding.current = setTimeout(() => out(true), UNLOCK_MS);
                }}
                onPointerUp={release}
                onPointerCancel={release}
                onClick={(e) => {
                    e.stopPropagation();
                    // A screen reader or a key presses it without a finger on it: then it is an ordinary button.
                    if (!e.detail || performance.now() - touched.current > 2000)
                        out(false);
                }}
            >
                <Icon name="lock" />
                <span>
                    {
                        // For translators: on the picture while the player's buttons are locked against touches.
                        tr("Locked · hold to unlock")
                    }
                </span>
            </button>
        </div>
    );
}

/** `start` says whether it plays faster now; `stop` brings the speed from before back. */
export function useHold(start: () => boolean, stop: () => void) {
    const [fast, setFast] = useState(false),
        on = useRef(false),
        held = useRef(false),
        timer = useRef<ReturnType<typeof setTimeout>>(undefined),
        from = useRef({ x: 0, y: 0 }),
        act = useRef({ start, stop });
    act.current = { start, stop };
    const end = () => {
        clearTimeout(timer.current);
        if (!on.current) return;
        on.current = false;
        setFast(false);
        act.current.stop();
    };
    useEffect(() => {
        // A finger lifted while the page was away is never reported.
        const away = () => document.hidden && end();
        document.addEventListener("visibilitychange", away);
        window.addEventListener("blur", end);
        return () => {
            document.removeEventListener("visibilitychange", away);
            window.removeEventListener("blur", end);
            clearTimeout(timer.current);
        };
    }, []);
    return {
        fast,
        end,
        /** The click that follows a hold isn't one. */
        wasHeld: () => held.current,
        surface: {
            onPointerDown: (e: PointerEvent<HTMLElement>) => {
                if (!e.isPrimary) return end();
                held.current = false;
                if (e.button !== 0) return;
                const element = e.currentTarget,
                    id = e.pointerId;
                from.current = { x: e.clientX, y: e.clientY };
                clearTimeout(timer.current);
                timer.current = setTimeout(() => {
                    if (!act.current.start()) return;
                    on.current = held.current = true;
                    setFast(true);
                    // A finger may wander over the controls; a mouse that leaves the picture lets go of it.
                    if (e.pointerType === "mouse") return;
                    try {
                        element.setPointerCapture(id);
                    } catch {}
                }, HOLD_MS);
            },
            onPointerMove: (e: PointerEvent<HTMLElement>) => {
                if (
                    !on.current &&
                    Math.hypot(
                        e.clientX - from.current.x,
                        e.clientY - from.current.y,
                    ) > STILL_PX
                )
                    clearTimeout(timer.current);
            },
            onPointerUp: end,
            onPointerCancel: end,
            onLostPointerCapture: end,
            onPointerLeave: end,
            onContextMenu: (e: MouseEvent) => {
                // A long press opens the browser's own menu on some phones.
                if (
                    on.current ||
                    (e.nativeEvent as globalThis.PointerEvent).pointerType ===
                        "touch"
                )
                    e.preventDefault();
            },
        },
    };
}
