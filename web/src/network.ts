/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
// AUTH-25 on web: a page isn't told which network it is on, only that something about it has changed.
import { guardSignIns, networkOptions, resolve } from "@pictureshow/core";
import { WhoAnswers } from "../core/src/who-answers";

const TICK_MS = 5000,
    /** A clock that stood this much longer than it should: the computer slept, and may have been carried away. */
    SLEPT_MS = 20_000,
    /** Wi-Fi to cable, or a VPN, may pass without a word to the page. */
    LASTS_MS = 5 * 60_000;
let network = 0,
    last = Date.now();
const changed = () => void network++;
function current() {
    if (Date.now() - last > SLEPT_MS) changed();
    last = Date.now();
    return network;
}
export function watchNetwork() {
    setInterval(current, TICK_MS);
    addEventListener("online", changed);
    addEventListener("offline", changed);
    addEventListener("pageshow", (e) => e.persisted && changed());
    document.addEventListener(
        "visibilitychange",
        () => document.visibilityState === "visible" && changed(),
    );
    (navigator as { connection?: EventTarget }).connection?.addEventListener(
        "change",
        changed,
    );
    guardSignIns(
        // The public info only: no sign-in, no name, no device id, and no redirect followed.
        new WhoAnswers(
            current,
            async (address) => {
                const url = resolve(address, "System/Info/Public"),
                    answer = await fetch(url, {
                        ...networkOptions(url),
                        cache: "no-store",
                        signal: AbortSignal.timeout(10_000),
                    });
                return answer.ok ? (await answer.json())?.Id : undefined;
            },
            LASTS_MS,
        ),
    );
}

/** Mobile data, or a line the viewer asked to be sparing with. Safari and Firefox don't tell. */
export function onMobileData() {
    const line = (
        navigator as { connection?: { saveData?: boolean; type?: string } }
    ).connection;
    return !!line?.saveData || line?.type === "cellular";
}
/** Whether a limit for mobile data means anything here: a phone or tablet, or such a line now. */
export const mobileDataHere = () =>
    onMobileData() ||
    // Not shown: CSS media query.
    matchMedia("(hover: none) and (pointer: coarse) and (max-width: 1400px)")
        .matches;
