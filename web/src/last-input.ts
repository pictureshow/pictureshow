/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// The viewer's last input (mouse, touch or keyboard/remote), tracked for the whole app
// from its first interaction, so a screen that opens later (the player's conversion
// notice) already knows how the viewer got there: Enter or a remote's Select on a
// detail page means keyboard, never "Click this note".
import { useSyncExternalStore } from "react";
import type { NoticeInput } from "@pictureshow/core/playback-information";

let current: NoticeInput | undefined;
let installed = false;
/** Where the mouse is, and whether the last report of it was a move: Safari also tells of one that stands still. */
let place: { x: number; y: number } | undefined,
    moved = false;
export const mouseMoved = () => moved;
const listeners = new Set<() => void>();

function set(value: NoticeInput) {
    document.documentElement.dataset.input = value;
    if (value === current) return;
    current = value;
    listeners.forEach((l) => l());
}

/** Before any interaction, a guess from the primary pointer: coarse means touch. */
function guess(): NoticeInput {
    return typeof matchMedia === "function" &&
        matchMedia("(pointer: coarse)").matches
        ? "touch"
        : "mouse";
}

/** Called once at app start; capture listeners see every input before any handler. */
export function installLastInput(target: Window = window) {
    if (installed) return;
    installed = true;
    target.document.documentElement.dataset.input = lastInput();
    let touched = -Infinity;
    target.addEventListener(
        "pointerdown",
        (e) => {
            if (e.pointerType !== "mouse") touched = e.timeStamp;
            else place = { x: e.clientX, y: e.clientY };
            set(e.pointerType === "mouse" ? "mouse" : "touch");
        },
        true,
    );
    // Where the mouse is matters again once it moves; the page sliding under a still one doesn't count, nor
    // does Safari telling the same place again, a fraction off.
    // And after a tap it tells of a mouse that isn't there.
    let at: { x: number; y: number } | undefined;
    target.addEventListener(
        "pointermove",
        (e) => {
            if (e.pointerType !== "mouse") return;
            const now = { x: e.clientX, y: e.clientY };
            moved = !place || Math.hypot(now.x - place.x, now.y - place.y) >= 3;
            if (moved) place = now;
            if (e.timeStamp - touched < 1000) return;
            if (at && Math.hypot(now.x - at.x, now.y - at.y) < 3) return;
            if (at) {
                target.document.documentElement.dataset.mouse = "";
                // The keyboard's ring goes with it, so one card at a time looks chosen.
                set("mouse");
            }
            at = now;
        },
        { capture: true, passive: true },
    );
    target.addEventListener(
        "keydown",
        (e) => {
            // A phone's own keyboard: whoever types on the glass still uses their finger, and the page they
            // get to opens at its top, without a ring.
            if (
                lastInput() === "touch" &&
                e.target instanceof Element &&
                e.target.matches("input, textarea") &&
                !/^(Tab|Arrow)/.test(e.key)
            )
                return;
            delete target.document.documentElement.dataset.mouse;
            // Whatever is told of the mouse next may be old news: only a move after that counts.
            at = undefined;
            // A shortcut chord is not navigation; any other key is the keyboard or a remote.
            if (!e.metaKey && !e.ctrlKey && !e.altKey) set("keyboard");
        },
        true,
    );
}

export function lastInput(): NoticeInput {
    return current ?? guess();
}

export function useLastInput(): NoticeInput {
    return useSyncExternalStore(
        (l) => {
            listeners.add(l);
            return () => listeners.delete(l);
        },
        lastInput,
        lastInput,
    );
}
