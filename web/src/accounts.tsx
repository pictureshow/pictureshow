import { PersonFace } from "./person";
import { encodeQrCode } from "../core/src/qr-code";
import { quickConnectApprovalUrl } from "../core/src/shell";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useRef, useState } from "react";
import { flushSync } from "react-dom";
import {
    Jellyfin,
    AnotherServer,
    ClientError,
    encode,
    suggestedAddress,
    tr,
    trn,
    type Account,
    type Server,
} from "@pictureshow/core";
import { serverLabel } from "@pictureshow/core/parity";
import { displayServer } from "../core/src/shell";
import { Icon } from "./icons";
import { Wall } from "./wall";
import { findOwnServer, onRealHost, type OwnServer } from "./own-server";
/** Somebody who was signed in here: who and where, never a token. */
export type Person = Pick<Account, "server" | "user"> & {
    /** The server ended the session; otherwise they signed out themselves. */
    ended?: true;
};
export const accountKey = (a: Person) => a.server.id + ":" + a.user.Id;
export const newDevice = () =>
    globalThis.crypto?.randomUUID?.() ??
    "web-" + Date.now() + "-" + Math.random().toString(36).slice(2);
export type Saved = {
    version: 1;
    accounts: Account[];
    servers: Server[];
    current?: string;
    /** AUTH-10: their cards stay until somebody removes them. */
    left?: Person[];
};
/** `accounts` without this person, whose card stays. */
export function withLeft(saved: Saved, who: Person, ended = false): Saved {
    const key = accountKey(who);
    return {
        ...saved,
        accounts: saved.accounts.filter((a) => accountKey(a) !== key),
        left: [
            ...(saved.left ?? []).filter((a) => accountKey(a) !== key),
            {
                server: who.server,
                user: { Id: who.user.Id, Name: who.user.Name },
                ...(ended && { ended: true as const }),
            },
        ],
        current: undefined,
    };
}
const key = "pictureshow.accounts.v1";
export function readSaved(): Saved {
    const text = localStorage.getItem(key);
    if (text) {
        const s = JSON.parse(text);
        if (
            s.version !== 1 ||
            !Array.isArray(s.accounts) ||
            !Array.isArray(s.servers) ||
            s.accounts.some(
                (a: Account) =>
                    !a?.accessToken || !a?.user?.Id || !a?.server?.url,
            )
        )
            throw Error(
                tr(
                    "Saved sign-ins could not be read. Retry without clearing browser data.",
                ),
            );
        return s;
    }
    const legacy = JSON.parse(
        sessionStorage.getItem("pictureshow.account") ?? "null",
    );
    const migrated: Saved = {
        version: 1,
        accounts: legacy?.accessToken ? [legacy] : [],
        servers: legacy?.server ? [legacy.server] : [],
        current: legacy?.accessToken ? accountKey(legacy) : undefined,
    };
    // Commit the persistent replacement before forgetting a working session.
    // A blocked write leaves the original available to the startup Retry flow.
    if (legacy?.accessToken) saveSaved(migrated);
    return migrated;
}
/** Runs when another tab has written them, or this page comes back out of the browser's cache. */
export function onSavedElsewhere(run: () => void) {
    const told = (e: StorageEvent) => (e.key === key || !e.key) && run(),
        back = (e: PageTransitionEvent) => e.persisted && run();
    window.addEventListener("storage", told);
    window.addEventListener("pageshow", back);
    return () => {
        window.removeEventListener("storage", told);
        window.removeEventListener("pageshow", back);
    };
}
// AUTH-31, for this browser. A page that is loaded again in its tab isn't an app that opens.
const askKey = "pictureshow.ask-who",
    openKey = "pictureshow.open";
export const asksWhoWatches = () => {
    try {
        return localStorage.getItem(askKey) === "yes";
    } catch {
        return false;
    }
};
export const askWhoWatches = (on: boolean) =>
    on ? localStorage.setItem(askKey, "yes") : localStorage.removeItem(askKey);
/** Somebody is watching in this tab. */
export function someoneWatches() {
    try {
        sessionStorage.setItem(openKey, "yes");
    } catch {}
}
/** What is saved, as the app opens with it: with nobody chosen when it is to ask. */
export function savedOnOpening(): Saved {
    const saved = readSaved();
    return asksWhoWatches() &&
        saved.accounts.length > 1 &&
        !sessionStorage.getItem(openKey)
        ? { ...saved, current: undefined }
        : saved;
}
export function saveSaved(s: Saved) {
    localStorage.setItem(key, JSON.stringify(s));
    sessionStorage.removeItem("pictureshow.account");
}
export function AccountChooser({
    saved,
    onSelect,
    onAgain,
    landOn,
    onLogin,
    onAdd,
    onRemove,
    onRemoveServer,
    onBack,
    onSignOut,
}: {
    saved: Saved;
    onSelect: (a: Account) => void;
    /** A card without a sign-in: to the sign-in page, with their name. */
    onAgain: (a: Person) => void;
    /** The card of whoever just signed out. */
    landOn?: string;
    onLogin: (s: Server) => void;
    onAdd: () => void;
    onRemove: (a: Person, opener?: HTMLElement) => void;
    onRemoveServer: (s: Server, opener?: HTMLElement) => void;
    onBack?: () => void;
    /** Present while someone is signed in: W-17 puts Sign out here too. */
    onSignOut?: () => void;
}) {
    const current = onSignOut
        ? saved.accounts.find((a) => accountKey(a) === saved.current)
        : undefined;
    return (
        <section className="account-page">
            <h1>
                {current
                    ? // For translators: heading of the screen that lists saved accounts.
                      tr("Accounts")
                    : tr("Who's watching?")}
            </h1>
            {saved.servers.map((s) => {
                // SHELL-01: a machine id is no name, and one server needs none.
                const name = displayServer(s, saved.servers);
                return (
                    <section key={s.id}>
                        <h2>{name ?? tr("Jellyfin server")}</h2>
                        <p className="muted">{s.url}</p>
                        <ul className="account-list">
                            {saved.accounts
                                .filter((a) => a.server.id === s.id)
                                .map((a) => (
                                    <li key={accountKey(a)}>
                                        <button
                                            className="account-card"
                                            data-autofocus={
                                                !landOn || undefined
                                            }
                                            data-focus={
                                                "account:" + accountKey(a)
                                            }
                                            onClick={() => onSelect(a)}
                                        >
                                            <PersonFace
                                                account={a}
                                                className="account-face"
                                            />
                                            <span>
                                                <span className="sr-only">
                                                    {tr("Continue as {user}", {
                                                        user: a.user.Name,
                                                    })}
                                                </span>
                                                <span aria-hidden="true">
                                                    {a.user.Name}
                                                </span>
                                            </span>
                                            {a === current && (
                                                <small>
                                                    {
                                                        // For translators: badge on the account currently signed in.
                                                        tr("Signed in")
                                                    }
                                                </small>
                                            )}
                                        </button>
                                    </li>
                                ))}
                            {(saved.left ?? [])
                                .filter((a) => a.server.id === s.id)
                                .map((a) => (
                                    <li key={accountKey(a)}>
                                        <button
                                            className="account-card"
                                            data-autofocus={
                                                !landOn ||
                                                landOn === accountKey(a) ||
                                                undefined
                                            }
                                            data-focus={
                                                "account:" + accountKey(a)
                                            }
                                            onClick={() => onAgain(a)}
                                        >
                                            <PersonFace
                                                account={a}
                                                className="account-face"
                                            />
                                            <span>{a.user.Name}</span>
                                            <small>
                                                {a.ended
                                                    ? tr(
                                                          "Session ended · Sign in again",
                                                      )
                                                    : tr(
                                                          "Signed out · Sign in again",
                                                      )}
                                            </small>
                                        </button>
                                    </li>
                                ))}
                            <li>
                                <button
                                    // Not shown: CSS class names.
                                    className="account-card account-add"
                                    aria-label={
                                        name
                                            ? tr("Add someone on {server}", {
                                                  server: name,
                                              })
                                            : tr("Add someone")
                                    }
                                    data-focus={"login:" + s.id}
                                    onClick={() => onLogin(s)}
                                >
                                    <span
                                        className="account-face"
                                        aria-hidden="true"
                                    >
                                        <Icon name="add" />
                                    </span>
                                    {tr("Add someone")}
                                </button>
                            </li>
                        </ul>
                        <details className="account-management">
                            <summary>
                                {name
                                    ? tr("Manage saved sign-ins on {server}", {
                                          server: name,
                                      })
                                    : tr("Manage saved sign-ins")}
                            </summary>
                            <p>
                                {tr(
                                    "Removing a sign-in only forgets it in this browser.",
                                )}
                            </p>
                            <ul className="account-list">
                                {[...saved.accounts, ...(saved.left ?? [])]
                                    .filter((a) => a.server.id === s.id)
                                    .map((a) => (
                                        <li key={accountKey(a)}>
                                            <button
                                                className="account-remove"
                                                data-focus={
                                                    "remove:" + accountKey(a)
                                                }
                                                onClick={(e) =>
                                                    onRemove(a, e.currentTarget)
                                                }
                                            >
                                                {tr("Remove {user}", {
                                                    user: a.user.Name,
                                                })}
                                            </button>
                                        </li>
                                    ))}
                            </ul>
                            <button
                                className="account-remove"
                                data-focus={"remove-server:" + s.id}
                                onClick={(e) =>
                                    onRemoveServer(s, e.currentTarget)
                                }
                            >
                                {name
                                    ? tr("Remove server {server}", {
                                          server: name,
                                      })
                                    : tr("Remove this server")}
                            </button>
                        </details>
                    </section>
                );
            })}
            <div className="actions">
                <button onClick={onAdd}>
                    <Icon name="add" />
                    {tr("Add a server")}
                </button>
                {current && (
                    <button data-focus="accounts:sign-out" onClick={onSignOut}>
                        {tr("Sign out")}
                    </button>
                )}
            </div>
        </section>
    );
}
export function Confirmation({
    question,
    note,
    action,
    busy,
    error,
    onCancel,
    onConfirm,
}: {
    question: string;
    note?: string;
    /** What the confirming button says, when it isn't Remove. */
    action?: string;
    busy: boolean;
    error: string;
    onCancel: () => void;
    onConfirm: () => void;
}) {
    const ref = useRef<HTMLDialogElement>(null);
    useEffect(() => {
        ref.current?.showModal();
        ref.current?.querySelector("button")?.focus();
        return () => ref.current?.close();
    }, []);
    const cancel = () => {
        if (!busy) {
            ref.current?.close();
            onCancel();
        }
    };
    return (
        <dialog
            ref={ref}
            aria-labelledby="confirm-title"
            onCancel={(e) => {
                e.preventDefault();
                if (!busy) cancel();
            }}
            onClick={(e) => {
                if (e.target === ref.current && !busy) cancel();
            }}
        >
            <h2 id="confirm-title">{question}</h2>
            <p>
                {note ??
                    tr(
                        "The server library and other browser installations are unchanged.",
                    )}
            </p>
            {error && <p role="alert">{error}</p>}
            <div className="actions">
                <button aria-disabled={busy} onClick={cancel}>
                    {tr("Cancel")}
                </button>
                <button
                    aria-disabled={busy}
                    onClick={() => {
                        if (!busy) onConfirm();
                    }}
                >
                    {action ?? (busy ? tr("Removing…") : tr("Remove"))}
                </button>
            </div>
        </dialog>
    );
}
export function ServerForm({
    busy,
    remembered,
    onRemembered,
    onAccounts,
    onSubmit,
}: {
    busy: boolean;
    remembered: Server[];
    onRemembered: (s: Server) => void;
    onAccounts?: () => void;
    onSubmit: (s: string) => void;
}) {
    const [address, setAddress] = useState(""),
        [missing, setMissing] = useState(false),
        // Asked once, where the app has an address of its own to ask.
        [asking, setAsking] = useState(() => onRealHost(location)),
        [own, setOwn] = useState<OwnServer>(),
        [typing, setTyping] = useState(false);
    useEffect(() => {
        if (!asking) return;
        let live = true;
        void findOwnServer().then((found) => {
            if (!live) return;
            setOwn(found);
            setAsking(false);
        });
        return () => {
            live = false;
        };
    }, []);
    const offered =
            own && !remembered.some((s) => s.id === own.id) ? own : undefined,
        // Typing is the last way in, and the first only when there is no other.
        field = typing || (!asking && !offered && !remembered.length),
        page = useRef<HTMLElement>(null);
    useEffect(() => {
        // What came late takes the focus nobody has used yet.
        if (
            page.current &&
            !page.current.contains(document.activeElement) &&
            !document.querySelector("dialog[open]")
        )
            page.current
                .querySelector<HTMLElement>("[data-autofocus]")
                ?.focus();
    }, [asking, field]);
    return (
        <section className="welcome" ref={page}>
            <Wall />
            <h1>
                {remembered.length
                    ? tr("Choose your server")
                    : offered
                      ? tr("Your server")
                      : tr("Connect to your server")}
            </h1>
            {remembered.length > 0 && (
                <section
                    className="server-cards"
                    aria-label={tr("Your servers")}
                >
                    {remembered.map((s, i) => (
                        <button
                            key={s.id}
                            data-autofocus={(!i && !typing) || undefined}
                            onClick={() => onRemembered(s)}
                        >
                            <Icon name="server" />
                            <span>
                                {serverLabel(s, remembered)}
                                <small>
                                    {s.url.replace(/^https?:\/\//, "")}
                                </small>
                            </span>
                            <Icon name="chevron-right" />
                        </button>
                    ))}
                </section>
            )}
            {offered && (
                <section
                    className="server-cards"
                    aria-label={tr("Your server")}
                >
                    {remembered.length > 0 && <h2>{tr("Your server")}</h2>}
                    <button
                        data-autofocus={
                            (!remembered.length && !typing) || undefined
                        }
                        aria-disabled={busy}
                        onClick={() => {
                            if (!busy) onSubmit(suggestedAddress(offered.url));
                        }}
                    >
                        <Icon name="server" />
                        <span>
                            {offered.name}
                            <small>
                                {offered.url.replace(/^https?:\/\//, "")}
                            </small>
                        </span>
                        <Icon name="chevron-right" />
                    </button>
                </section>
            )}
            {asking && !field && !remembered.length && (
                <p role="status">{tr("Looking for your server…")}</p>
            )}
            {field ? (
                <form
                    noValidate
                    onSubmit={(e) => {
                        e.preventDefault();
                        if (!address.trim()) {
                            setMissing(true);
                            document.getElementById("server")?.focus();
                            return;
                        }
                        if (!busy) onSubmit(address);
                    }}
                >
                    <label htmlFor="server" className="sr-only">
                        {tr("Server address")}
                    </label>
                    <input
                        data-autofocus
                        id="server"
                        inputMode="url"
                        autoComplete="url"
                        autoCapitalize="none"
                        spellCheck={false}
                        placeholder={tr("Server address")}
                        aria-required="true"
                        aria-invalid={missing || undefined}
                        value={address}
                        onChange={(e) => {
                            setAddress(e.target.value);
                            if (e.target.value.trim()) setMissing(false);
                        }}
                        aria-describedby={
                            missing ? "server-missing" : undefined
                        }
                    />
                    {missing && (
                        <p
                            id="server-missing"
                            className="field-error"
                            role="alert"
                        >
                            {tr(
                                "Type your server's address, like jellyfin.example.com",
                            )}
                        </p>
                    )}
                    <button className="primary" aria-disabled={busy}>
                        {busy ? tr("Connecting…") : tr("Connect")}
                    </button>
                </form>
            ) : (
                <button className="link" onClick={() => setTyping(true)}>
                    {tr("Type an address")}
                </button>
            )}
            {onAccounts && (
                <button className="secondary" onClick={onAccounts}>
                    {tr("Remembered accounts")}
                </button>
            )}
        </section>
    );
}
export function SignIn({
    client,
    label = client.server.name,
    accounts,
    initialUsername = "",
    onAccount,
    onError,
    onBack,
}: {
    client: Jellyfin;
    accounts?: Account[];
    label?: string;
    initialUsername?: string;
    onAccount: (a: Account) => void;
    onError: (e: unknown) => void;
    onBack: () => void;
}) {
    const [signInError, setSignInError] = useState(false);
    const [username, setUsername] = useState(initialUsername),
        [password, setPassword] = useState(""),
        [shown, setShown] = useState(false),
        [busy, setBusy] = useState(false),
        [users, setUsers] = useState<{ Id: string; Name: string }[]>([]),
        [way, setWay] = useState<"code" | "password">(),
        /** The code opened by itself, so Back leaves sign-in from there. */
        [own, setOwn] = useState(false),
        [code, setCode] = useState(""),
        [announcement, setAnnouncement] = useState(""),
        [enabled, setEnabled] = useState<boolean>(),
        [quickError, setQuickError] = useState(""),
        [retry, setRetry] = useState(0),
        [renewed, setRenewed] = useState(false),
        [picked, setPicked] = useState<string>(),
        [allUsers, setAllUsers] = useState(false),
        [missing, setMissing] = useState(false);
    const alive = useRef(true),
        inflight = useRef(false),
        seen = useRef(
            (() => {
                try {
                    return (
                        sessionStorage.getItem(
                            "pictureshow.quick-announced." + client.server.id,
                        ) ?? ""
                    );
                } catch {
                    return "";
                }
            })(),
        );
    const key = "pictureshow.quick." + client.server.id,
        quick = way === "code",
        setQuick = (on: boolean) => {
            setOwn(false);
            setWay(on ? "code" : "password");
        };
    useEffect(() => {
        // The code comes first: nobody has to type. A server that doesn't say whether it has them gets the form.
        if (way || enabled === undefined) return;
        setOwn(enabled);
        setWay(enabled ? "code" : "password");
    }, [way, enabled]);
    useEffect(() => {
        const late = setTimeout(
            () => setEnabled((known) => known ?? false),
            4000,
        );
        return () => clearTimeout(late);
    }, []);
    const page = useRef<HTMLElement>(null);
    useEffect(() => {
        if (way && !page.current?.contains(document.activeElement))
            page.current
                ?.querySelector<HTMLElement>("[data-autofocus]")
                ?.focus();
    }, [way]);
    useEffect(() => {
        alive.current = true;
        client.request<boolean>("QuickConnect/Enabled").then(
            (on) => alive.current && setEnabled(on),
            (e) => {
                if (!alive.current) return;
                setEnabled(false);
                if (e instanceof AnotherServer) onError(e);
            },
        );
        client.request<{ Id: string; Name: string }[]>("Users/Public").then(
            (all) => alive.current && setUsers(all),
            () => {},
        );
        return () => {
            alive.current = false;
        };
    }, [client.server.id]);
    useEffect(() => {
        const back = (e: KeyboardEvent) => {
            if (
                e.key === "Escape" ||
                (e.key === "Backspace" &&
                    !(e.target as HTMLElement).matches("input"))
            ) {
                e.preventDefault();
                e.stopImmediatePropagation();
                if (quick && !own) {
                    setQuick(false);
                } else {
                    sessionStorage.removeItem(key);
                    onBack();
                }
            }
        };
        window.addEventListener("keydown", back, true);
        return () => window.removeEventListener("keydown", back, true);
    }, [quick, own, onBack]);
    useEffect(() => {
        if (!quick) return;
        let cancelled = false,
            timer: ReturnType<typeof setTimeout>;
        async function poll() {
            try {
                let pending = JSON.parse(sessionStorage.getItem(key) ?? "null");
                if (!pending || pending.deviceId !== client.deviceId) {
                    pending = {
                        ...(await client.request<{
                            Code: string;
                            Secret: string;
                        }>("QuickConnect/Initiate", {})),
                        deviceId: client.deviceId,
                    };
                    if (!/^\d{6}$/.test(pending.Code) || !pending.Secret)
                        throw Error(
                            tr(
                                "The server returned an invalid Quick Connect code.",
                            ),
                        );
                    sessionStorage.setItem(key, JSON.stringify(pending));
                }
                if (cancelled) return;
                setCode(pending.Code);
                if (seen.current !== pending.Code) {
                    seen.current = pending.Code;
                    setAnnouncement(pending.Code.split("").join(" "));
                    try {
                        sessionStorage.setItem(
                            "pictureshow.quick-announced." + client.server.id,
                            pending.Code,
                        );
                    } catch {}
                }
                const response = await client.request<{
                    Authenticated: boolean;
                }>("QuickConnect/Connect?secret=" + encode(pending.Secret));
                if (cancelled) return;
                if (response.Authenticated) {
                    const dto = await client.request<any>(
                        "Users/AuthenticateWithQuickConnect",
                        { Secret: pending.Secret },
                    );
                    if (cancelled) return;
                    sessionStorage.removeItem(key);
                    onAccount(client.accept(dto));
                    return;
                }
                timer = setTimeout(poll, 5000);
            } catch (e) {
                if (cancelled) return;
                if (
                    e instanceof ClientError &&
                    ["EXPIRED", "NOT_FOUND"].includes(e.kind)
                ) {
                    sessionStorage.removeItem(key);
                    setRenewed(true);
                    timer = setTimeout(poll, 100);
                } else {
                    // The page says it, with the way on.
                    if (e instanceof AnotherServer) onError(e);
                    setQuickError(
                        e instanceof Error
                            ? e.message
                            : tr("Quick Connect could not connect."),
                    );
                }
            }
        }
        void poll();
        return () => {
            cancelled = true;
            clearTimeout(timer);
        };
    }, [quick, retry, client.server.id]);
    const spoken = announcement,
        passwordInstead = (
            <button
                className="secondary"
                data-autofocus
                onClick={() => {
                    setQuick(false);
                }}
            >
                {tr("Use a password")}
            </button>
        );
    return (
        <section className="signin" ref={page}>
            <Wall server={client.server} accounts={accounts} />
            <h1>{tr("Sign in")}</h1>
            <p className="eyebrow">
                {quick && initialUsername
                    ? `${initialUsername} · ${label}`
                    : label}
            </p>
            {!way ? (
                passwordInstead
            ) : quick ? (
                <>
                    <div className="quick-code">
                        <output
                            aria-live="off"
                            className={code ? "code" : undefined}
                            aria-label={
                                code
                                    ? code.split("").join(" ")
                                    : tr("Getting a code")
                            }
                        >
                            {code || tr("Getting a code")}
                        </output>
                        {code && (
                            <ApprovalQR
                                server={client.server.url}
                                code={code}
                            />
                        )}
                    </div>
                    <p>
                        {tr(
                            "Enter this code where you are signed in already: in Pictureshow under Settings → Account, in another Jellyfin app under your profile, or at {server}.",
                            { server: client.server.url },
                        )}
                    </p>
                    <p className="sr-only" role="status">
                        {spoken
                            ? renewed
                                ? // For translators: spoken aloud to a screen reader; {code} is the six digits separated by spaces.
                                  tr("New code. The old code expired. {code}", {
                                      code: spoken,
                                  })
                                : spoken
                            : ""}
                    </p>
                    {!quickError && (
                        <p>
                            {renewed
                                ? tr(
                                      "The previous code expired. Use the new code.",
                                  )
                                : tr("Waiting for approval.")}
                        </p>
                    )}
                    {quickError && (
                        <div role="alert">
                            <p>{quickError}</p>
                            <button
                                onClick={() => {
                                    setQuickError("");
                                    setRetry((x) => x + 1);
                                }}
                            >
                                {tr("Retry Quick Connect")}
                            </button>
                        </div>
                    )}
                    {passwordInstead}
                </>
            ) : (
                <>
                    <form
                        noValidate
                        onSubmit={async (e) => {
                            e.preventDefault();
                            if (inflight.current) return;
                            if (!username.trim()) {
                                setMissing(true);
                                document.getElementById("username")?.focus();
                                return;
                            }
                            inflight.current = true;
                            setBusy(true);
                            setSignInError(false);
                            try {
                                const a = await client.authenticate(
                                    username,
                                    password,
                                );
                                if (alive.current) {
                                    onAccount(a);
                                    setPassword("");
                                    sessionStorage.removeItem(key);
                                }
                            } catch (e) {
                                if (alive.current) {
                                    if (e instanceof AnotherServer)
                                        setPassword("");
                                    onError(e);
                                    setSignInError(true);
                                    const passwordField =
                                        document.getElementById(
                                            "password",
                                        ) as HTMLInputElement | null;
                                    passwordField?.focus();
                                    passwordField?.select();
                                }
                            } finally {
                                inflight.current = false;
                                if (alive.current) setBusy(false);
                            }
                        }}
                    >
                        <label htmlFor="username" className="sr-only">
                            {tr("Username")}
                        </label>
                        <input
                            data-autofocus={!initialUsername || undefined}
                            id="username"
                            placeholder={tr("Username")}
                            autoComplete="username"
                            autoCapitalize="none"
                            enterKeyHint="next"
                            aria-required="true"
                            aria-invalid={missing || undefined}
                            aria-describedby={
                                missing ? "username-missing" : undefined
                            }
                            value={username}
                            onChange={(e) => {
                                setUsername(e.target.value);
                                if (e.target.value.trim()) setMissing(false);
                            }}
                            onKeyDown={(e) => {
                                if (e.key === "Enter") {
                                    e.preventDefault();
                                    document
                                        .getElementById("password")
                                        ?.focus();
                                }
                            }}
                        />
                        {missing && (
                            <p
                                id="username-missing"
                                className="field-error"
                                role="alert"
                            >
                                {tr("Enter your username.")}
                            </p>
                        )}
                        {picked !== undefined && picked === username && (
                            <p className="signing-in-as" id="signing-in-as">
                                {withStrong(
                                    tr("Signing in as {name}", {
                                        name: "\u0000",
                                    }),
                                    "\u0000",
                                    picked,
                                )}
                                {" · "}
                                <button
                                    type="button"
                                    className="link"
                                    onClick={() => {
                                        setPicked(undefined);
                                        setUsername("");
                                        document
                                            .getElementById("username")
                                            ?.focus();
                                    }}
                                >
                                    {tr("Not you?")}
                                </button>
                            </p>
                        )}
                        <label htmlFor="password" className="sr-only">
                            {tr("Password")}
                        </label>
                        <div className="password-field">
                            <input
                                data-autofocus={!!initialUsername || undefined}
                                id="password"
                                placeholder={tr("Password")}
                                type={shown ? "text" : "password"}
                                autoComplete="current-password"
                                enterKeyHint="go"
                                aria-describedby={
                                    [
                                        picked !== undefined &&
                                        picked === username
                                            ? "signing-in-as"
                                            : "",
                                        signInError ? "app-error-message" : "",
                                    ]
                                        .filter(Boolean)
                                        .join(" ") || undefined
                                }
                                aria-invalid={signInError || undefined}
                                value={password}
                                onChange={(e) => {
                                    setPassword(e.target.value);
                                    setSignInError(false);
                                }}
                            />
                            <button
                                type="button"
                                aria-pressed={shown}
                                aria-label={
                                    shown
                                        ? tr("Hide password")
                                        : tr("Show password")
                                }
                                onClick={() => setShown(!shown)}
                            >
                                <Icon name="eye" />
                            </button>
                        </div>
                        <button className="primary" aria-disabled={busy}>
                            {busy ? tr("Signing in…") : tr("Sign in")}
                        </button>
                    </form>
                    {enabled ? (
                        <button
                            className="secondary"
                            aria-disabled={busy}
                            onClick={() => {
                                if (inflight.current) return;
                                setQuick(true);
                                setQuickError("");
                            }}
                        >
                            {tr("Use a code")}
                        </button>
                    ) : (
                        <p className="muted">
                            {enabled === undefined
                                ? ""
                                : tr(
                                      "Quick Connect is disabled on this server.",
                                  )}
                        </p>
                    )}
                    {users.length > 0 && (
                        <section className="user-picker">
                            <h2>{tr("Or choose your name")}</h2>
                            <div className="actions">
                                {(allUsers || users.length <= 8
                                    ? users
                                    : users.slice(0, 8)
                                ).map((u, i) => (
                                    <button
                                        key={u.Id}
                                        type="button"
                                        data-user-index={i}
                                        aria-pressed={
                                            picked === u.Name &&
                                            username === u.Name
                                        }
                                        onClick={() => {
                                            setUsername(u.Name);
                                            setPicked(u.Name);
                                            setMissing(false);
                                            document
                                                .getElementById("password")
                                                ?.focus();
                                        }}
                                    >
                                        {u.Name}
                                    </button>
                                ))}
                                {users.length > 8 && !allUsers && (
                                    <button
                                        type="button"
                                        // Not shown: CSS class names.
                                        className="link show-all"
                                        onClick={() => {
                                            // This button goes away; keep focus where the
                                            // list grew, on the first newly shown user.
                                            flushSync(() => setAllUsers(true));
                                            document
                                                .querySelector<HTMLElement>(
                                                    // Not shown: CSS selector.
                                                    ".user-picker button[data-user-index='8']",
                                                )
                                                ?.focus();
                                        }}
                                    >
                                        {trn(
                                            users.length,
                                            "Show {n} user",
                                            "Show all {n} users",
                                        )}
                                    </button>
                                )}
                            </div>
                        </section>
                    )}
                </>
            )}
        </section>
    );
}

function withStrong(text: string, marker: string, value: string) {
    const at = text.indexOf(marker);
    if (at < 0) return text;
    return (
        <>
            {text.slice(0, at)}
            <strong>{value}</strong>
            {text.slice(at + marker.length)}
        </>
    );
}

function ApprovalQR({ server, code }: { server: string; code: string }) {
    const qr = React.useMemo(() => {
        const url = quickConnectApprovalUrl(server, code);
        return url ? encodeQrCode(url) : null;
    }, [server, code]);
    if (!qr) return null;
    const size = qr.length + 8;
    return (
        <svg
            role="img"
            aria-label={tr("Scan to approve with Quick Connect")}
            viewBox={"0 0 " + size + " " + size}
            shapeRendering="crispEdges"
        >
            <rect width={size} height={size} fill="white" />
            <path
                fill="black"
                d={qr
                    .map((row, y) =>
                        row
                            .map((on, x) =>
                                on
                                    ? "M" + (x + 4) + " " + (y + 4) + "h1v1h-1z"
                                    : "",
                            )
                            .join(""),
                    )
                    .join("")}
            />
        </svg>
    );
}
