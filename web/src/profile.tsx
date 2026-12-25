/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useState, useRef, useEffect } from "react";
import {
    type Account,
    ClientError,
    type Jellyfin,
    tr,
    trn,
} from "@pictureshow/core";
import {
    profilePinNeeded,
    profilePinChangeAllowed,
    profilePinAttempt,
    profilePinAwayRuns,
    profilePinRelock,
    profilePinCooldown,
    profilePinLockedOut,
    validProfilePin,
    PROFILE_PIN_MAX,
    type ProfileLock,
} from "../core/src/profile-lock";
import {
    normalizeQuickConnectCode,
    validQuickConnectCode,
    quickConnectApprovalResult,
    type QuickConnectApprovalResult,
} from "../core/src/quick-connect";
import { Sheet } from "./sheet";
import { accountKey } from "./accounts";

const key = (a: Account) => "pictureshow.pin." + accountKey(a);
const read = (a: Account): ProfileLock | null =>
    JSON.parse(localStorage.getItem(key(a)) ?? "null");
export function forgetPin(a: Account) {
    localStorage.removeItem(key(a));
    proof.delete(a);
}
export const proof = new WeakSet<Account>();
export function needsPin(a: Account, switching = false) {
    const lock = read(a);
    return (
        !!lock &&
        (profilePinLockedOut(lock) ||
            profilePinNeeded(lock, switching ? "SWITCH" : "START", false))
    );
}
/** Told on `window` when somebody is back after five minutes or more (AUTH-18). */
const CAME_BACK = "pictureshow:came-back";
export function useRelock(a: Account | undefined, lock: () => void) {
    const latest = useRef(lock);
    latest.current = lock;
    useEffect(() => {
        if (!a) return;
        let away: number | null = null;
        function check() {
            const pip = document.pictureInPictureElement;
            const now = performance.now();
            if (
                profilePinAwayRuns(
                    !document.hidden,
                    !!pip,
                    pip instanceof HTMLVideoElement &&
                        !pip.paused &&
                        !pip.ended,
                )
            ) {
                away ??= now;
                return;
            }
            if (profilePinRelock(away, now)) {
                proof.delete(a!);
                window.dispatchEvent(new Event(CAME_BACK));
                if (needsPin(a!)) latest.current();
            }
            away = null;
        }
        const events = [
            "visibilitychange",
            "leavepictureinpicture",
            "enterpictureinpicture",
            "play",
            "pause",
            "ended",
        ];
        events.forEach((e) => document.addEventListener(e, check, true));
        check();
        return () =>
            events.forEach((e) => document.removeEventListener(e, check, true));
    }, [a]);
}
async function hash(
    pin: string,
    salt = btoa(
        String.fromCharCode(...crypto.getRandomValues(new Uint8Array(16))),
    ),
) {
    const encoder = new TextEncoder();
    const material = await crypto.subtle.importKey(
        "raw",
        encoder.encode(pin),
        "PBKDF2",
        false,
        ["deriveBits"],
    );
    const bytes = await crypto.subtle.deriveBits(
        {
            name: "PBKDF2",
            salt: encoder.encode(salt),
            hash: "SHA-256",
            iterations: 600000,
        },
        material,
        256,
    );
    return salt + "." + btoa(String.fromCharCode(...new Uint8Array(bytes)));
}
type Action = "unlock" | "change" | "remove" | "ask";
export function Pin({
    account,
    action,
    close,
    done,
    forgot,
}: {
    account: Account;
    action: Action;
    close: () => void;
    done: () => void;
    forgot: () => void;
}) {
    const [old, setOld] = useState(() => read(account)),
        [verify, setVerify] = useState(
            () =>
                action === "unlock" ||
                !profilePinChangeAllowed(old, false, proof.has(account)),
        ),
        [first, setFirst] = useState(""),
        [pin, setPin] = useState(""),
        [error, setError] = useState(""),
        [busy, setBusy] = useState(false),
        [now, setNow] = useState(() => performance.now());
    const one = useRef<HTMLButtonElement>(null),
        ok = useRef<HTMLButtonElement>(null),
        pad = useRef<HTMLDivElement>(null),
        alive = useRef(false),
        /** Typed for the next step while this one is still being checked. */
        early = useRef(""),
        typing = useRef(false);
    const locked = verify && old && profilePinLockedOut(old),
        wait = verify && old ? profilePinCooldown(old, now) : 0;
    useEffect(() => {
        alive.current = true;
        return () => {
            alive.current = false;
        };
    }, []);
    useEffect(() => {
        if (!wait) {
            one.current?.focus();
            return;
        }
        if (locked) return;
        const timer = setInterval(() => setNow(performance.now()), 500);
        return () => clearInterval(timer);
    }, [!!wait, locked]);
    function enter(value: string, typed = false) {
        if (busy || wait) return;
        setPin(value.slice(0, PROFILE_PIN_MAX));
        setError("");
        if (!value || typed)
            requestAnimationFrame(() => (value ? ok : one).current?.focus());
    }
    async function submit() {
        if (busy || wait) return;
        if (!validProfilePin(pin)) {
            setError(tr("Enter 4 to 8 digits."));
            return;
        }
        // The buttons rest meanwhile, and a key pressed then has to land somewhere.
        pad.current?.focus();
        let next = "";
        const goesOn = () => {
            next = early.current;
        };
        setBusy(true);
        try {
            if (verify && old) {
                const correct =
                    (await hash(pin, old.hash.split(".")[0])) === old.hash;
                if (!alive.current) return;
                const latest = read(account);
                if (!latest || latest.hash !== old.hash) {
                    close();
                    return;
                }
                const time = performance.now(),
                    lock = profilePinAttempt(latest, time, correct);
                localStorage.setItem(key(account), JSON.stringify(lock));
                setOld(lock);
                setNow(time);
                if (!correct || lock.failures) {
                    setError(tr("Incorrect PIN. Try again."));
                    return;
                }
                if (action === "unlock") {
                    done();
                    return;
                }
                if (action === "change") {
                    setVerify(false);
                    goesOn();
                    return;
                }
            }
            if (action === "change") {
                if (!first) {
                    setFirst(pin);
                    goesOn();
                    return;
                }
                if (first !== pin) {
                    setFirst("");
                    setError(
                        tr("Those PINs didn't match. Type the new PIN again."),
                    );
                    return;
                }
                const digest = await hash(pin);
                if (!alive.current) return;
                localStorage.setItem(
                    key(account),
                    JSON.stringify({
                        hash: digest,
                        askOnStart: old?.askOnStart ?? true,
                    }),
                );
            } else if (action === "ask" && old)
                localStorage.setItem(
                    key(account),
                    JSON.stringify({
                        hash: old.hash,
                        askOnStart: !(old.askOnStart ?? true),
                    }),
                );
            else if (action === "remove") forgetPin(account);
            proof.delete(account);
            done();
        } catch {
            setError(
                tr(
                    "PIN storage requires a secure browser connection and access to local storage.",
                ),
            );
        } finally {
            setPin(next.slice(0, PROFILE_PIN_MAX));
            early.current = "";
            setBusy(false);
            requestAnimationFrame(() => (next ? ok : one).current?.focus());
        }
    }
    return (
        <Sheet title={account.user.Name} close={close}>
            <div
                className="pin"
                ref={pad}
                tabIndex={-1}
                onKeyDown={(e) => {
                    const typed = typing.current;
                    typing.current = /^\d$/.test(e.key);
                    if (typing.current) {
                        e.preventDefault();
                        if (busy) early.current += e.key;
                        else enter(pin + e.key, true);
                    } else if (e.key === "Enter" && typed && !busy) {
                        // Right behind the last digit, before OK has the focus.
                        e.preventDefault();
                        void submit();
                    } else if (e.key === "Backspace") {
                        e.preventDefault();
                        enter(pin.slice(0, -1), true);
                    }
                }}
            >
                <h3>
                    {verify
                        ? tr("Enter your PIN")
                        : first
                          ? tr("Confirm your PIN")
                          : tr("Choose a PIN")}
                </h3>
                <p>
                    {locked
                        ? tr(
                              "Too many attempts. Sign in again to set a new PIN.",
                          )
                        : wait
                          ? trn(
                                Math.ceil(wait / 1000),
                                "Try again in {n} second.",
                                "Try again in {n} seconds.",
                            )
                          : tr("4 to 8 digits · Only on this device")}
                </p>
                {!locked && (
                    <>
                        <output
                            aria-label={trn(
                                pin.length,
                                "{n} digit entered",
                                "{n} digits entered",
                            )}
                        >
                            {"●".repeat(pin.length) || "—"}
                        </output>
                        <div className="pin-pad">
                            {[1, 2, 3, 4, 5, 6, 7, 8, 9, "⌫", 0, "OK"].map(
                                (n) => (
                                    <button
                                        key={n}
                                        ref={
                                            n === 1
                                                ? one
                                                : n === "OK"
                                                  ? ok
                                                  : null
                                        }
                                        disabled={
                                            busy ||
                                            !!wait ||
                                            (!pin && typeof n === "string")
                                        }
                                        onClick={() =>
                                            n === "OK"
                                                ? void submit()
                                                : enter(
                                                      n === "⌫"
                                                          ? pin.slice(0, -1)
                                                          : pin + n,
                                                  )
                                        }
                                    >
                                        {n === "OK" ? tr("OK") : n}
                                    </button>
                                ),
                            )}
                        </div>
                    </>
                )}
                {error && !wait && <p role="alert">{error}</p>}
                {verify && (
                    <button onClick={forgot}>
                        {tr("Forgot PIN? Sign in again")}
                    </button>
                )}
            </div>
        </Sheet>
    );
}
export function ProfileSettings({
    client,
    forgot,
}: {
    client: Jellyfin;
    forgot: () => void;
}) {
    const account = client.account!,
        lock = read(account);
    const [action, setAction] = useState<Action>(),
        [approve, setApprove] = useState(false),
        // Letting a device in takes the PIN each time, and again after five minutes away.
        [entered, setEntered] = useState(false);
    useEffect(() => {
        const ask = () => setEntered(false);
        window.addEventListener(CAME_BACK, ask);
        return () => window.removeEventListener(CAME_BACK, ask);
    }, []);
    useEffect(
        () => () => {
            proof.delete(account);
        },
        [account],
    );
    function change(a: Action) {
        if (lock && proof.has(account) && a !== "change") {
            if (a === "remove") forgetPin(account);
            else
                localStorage.setItem(
                    key(account),
                    JSON.stringify({
                        ...lock,
                        askOnStart: !(lock.askOnStart ?? true),
                    }),
                );
            proof.delete(account);
            setAction(undefined);
            redraw((v) => v + 1);
        } else setAction(a);
    }
    const [, redraw] = useState(0);
    return (
        <>
            <button className="ps-choice" onClick={() => change("change")}>
                {lock ? tr("Change profile PIN") : tr("Set a PIN")}
                <span>{lock ? tr("On") : tr("Off")}</span>
            </button>
            {lock && (
                <>
                    <button className="ps-choice" onClick={() => change("ask")}>
                        {tr("Ask when Pictureshow opens")}
                        <span>
                            {lock.askOnStart !== false ? tr("On") : tr("Off")}
                        </span>
                    </button>
                    <button
                        className="ps-choice"
                        onClick={() => change("remove")}
                    >
                        {tr("Remove PIN")}
                    </button>
                </>
            )}
            <button
                className="ps-choice"
                onClick={() => {
                    setEntered(false);
                    setApprove(true);
                }}
            >
                {tr("Approve a sign-in")}
                <span>{tr("Quick Connect")}</span>
            </button>
            {action && (
                <Pin
                    action={action}
                    account={account}
                    close={() => setAction(undefined)}
                    done={() => setAction(undefined)}
                    forgot={forgot}
                />
            )}
            {approve && lock && !entered && (
                <Pin
                    action="unlock"
                    account={account}
                    close={() => setApprove(false)}
                    done={() => setEntered(true)}
                    forgot={forgot}
                />
            )}
            {approve && (!lock || entered) && (
                <Approval client={client} close={() => setApprove(false)} />
            )}
        </>
    );
}
function approvalMessage(result: QuickConnectApprovalResult): string {
    switch (result) {
        case "INVALID_INPUT":
            return tr("Enter the six characters shown on the other screen.");
        case "APPROVED":
            return tr("Approved. The other device can now sign in.");
        case "DISABLED":
            return tr("Quick Connect is disabled on this server.");
        case "WRONG_OR_EXPIRED":
            return tr("Code incorrect or expired. Get a new code.");
        case "SIGN_IN_REQUIRED":
            return tr("Sign in again.");
        case "OFFLINE":
            return tr("Couldn't reach your server.");
        case "FAILED":
            return tr("Couldn’t approve this sign-in. Try again.");
    }
}
function Approval({ client, close }: { client: Jellyfin; close: () => void }) {
    const [code, setCode] = useState(""),
        [result, setResult] = useState<QuickConnectApprovalResult>(),
        [busy, setBusy] = useState(false);
    async function approve() {
        if (busy) return;
        if (!validQuickConnectCode(code)) {
            setResult("INVALID_INPUT");
            return;
        }
        setBusy(true);
        const enabled = () => client.request<boolean>("QuickConnect/Enabled");
        try {
            if (!(await enabled())) {
                setResult("DISABLED");
                return;
            }
            setResult(
                quickConnectApprovalResult(
                    200,
                    await client.request<boolean>(
                        "QuickConnect/Authorize?code=" +
                            normalizeQuickConnectCode(code),
                        undefined,
                        "POST",
                    ),
                ),
            );
        } catch (e) {
            const status = e instanceof ClientError ? e.status : undefined;
            setResult(
                status === 401 && (await enabled().catch(() => true)) === false
                    ? "DISABLED"
                    : status
                      ? quickConnectApprovalResult(status, null)
                      : "OFFLINE",
            );
        } finally {
            setBusy(false);
        }
    }
    return (
        <Sheet title={tr("Approve a sign-in")} close={close}>
            <p>
                {tr(
                    "On the new device, choose “Use a code”. Other Jellyfin apps call it Quick Connect. Type the 6 characters it shows here, and it's signed in as {user}.",
                    { user: client.account!.user.Name },
                )}
            </p>
            <p>
                {/* For translators: a warning. "it" is the device the code is from. */}
                {tr(
                    "Only type a code from a device you know: it can then do everything {user} can.",
                    { user: client.account!.user.Name },
                )}
            </p>
            {result !== "APPROVED" && (
                <form
                    onSubmit={(e) => {
                        e.preventDefault();
                        void approve();
                    }}
                >
                    <label>
                        {tr("Quick Connect code")}
                        <input
                            autoComplete="off"
                            disabled={busy}
                            value={code}
                            onChange={(e) => setCode(e.target.value)}
                        />
                    </label>
                    <button disabled={busy}>
                        {busy ? tr("Approving…") : tr("Approve")}
                    </button>
                </form>
            )}
            {result && <p role="status">{approvalMessage(result)}</p>}
        </Sheet>
    );
}
