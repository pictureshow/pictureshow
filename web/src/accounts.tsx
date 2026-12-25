import { PersonFace } from "./person";
import { encodeQrCode } from "../core/src/qr-code";
import { quickConnectApprovalUrl } from "../core/src/shell";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import React, { useEffect, useRef, useState } from "react";
import { flushSync } from "react-dom";
import {
    Jellyfin,
    ClientError,
    encode,
    type Account,
    type Server,
} from "@pictureshow/core";
import { serverLabel } from "@pictureshow/core/parity";
import { displayServer } from "../core/src/shell";
import { Icon } from "./icons";
import { Wall } from "./wall";
import { findOwnServer, onRealHost, type OwnServer } from "./own-server";
export const accountKey = (a: Account) => a.server.id + ":" + a.user.Id;
export const newDevice = () =>
    globalThis.crypto?.randomUUID?.() ??
    "web-" + Date.now() + "-" + Math.random().toString(36).slice(2);
export type Saved = {
    version: 1;
    accounts: Account[];
    servers: Server[];
    current?: string;
};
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
                "Saved sign-ins could not be read. Retry without clearing browser data.",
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
export function saveSaved(s: Saved) {
    localStorage.setItem(key, JSON.stringify(s));
    sessionStorage.removeItem("pictureshow.account");
}
export function AccountChooser({
    saved,
    onSelect,
    onLogin,
    onAdd,
    onRemove,
    onRemoveServer,
    onBack,
    onSignOut,
}: {
    saved: Saved;
    onSelect: (a: Account) => void;
    onLogin: (s: Server) => void;
    onAdd: () => void;
    onRemove: (a: Account, opener?: HTMLElement) => void;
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
            <h1>{current ? "Accounts" : "Who's watching?"}</h1>
            {saved.servers.map((s) => {
                // SHELL-01: a machine id is no name, and one server needs none.
                const name = displayServer(s, saved.servers),
                    on = name ? " on " + name : "";
                return (
                    <section key={s.id}>
                        <h2>{name ?? "Jellyfin server"}</h2>
                        <p className="muted">{s.url}</p>
                        <ul className="account-list">
                            {saved.accounts
                                .filter((a) => a.server.id === s.id)
                                .map((a) => (
                                    <li key={accountKey(a)}>
                                        <button
                                            className="account-card"
                                            data-autofocus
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
                                                    Continue as{" "}
                                                </span>
                                                {a.user.Name}
                                            </span>
                                            {a === current && (
                                                <small>Signed in</small>
                                            )}
                                        </button>
                                    </li>
                                ))}
                            <li>
                                <button
                                    className="account-card account-add"
                                    aria-label={"Add someone" + on}
                                    data-focus={"login:" + s.id}
                                    onClick={() => onLogin(s)}
                                >
                                    <span
                                        className="account-face"
                                        aria-hidden="true"
                                    >
                                        <Icon name="add" />
                                    </span>
                                    Add someone
                                </button>
                            </li>
                        </ul>
                        <details className="account-management">
                            <summary>Manage saved sign-ins{on}</summary>
                            <p>
                                Removing a sign-in only forgets it in this
                                browser.
                            </p>
                            <ul className="account-list">
                                {saved.accounts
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
                                                Remove {a.user.Name}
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
                                    ? "Remove server " + name
                                    : "Remove this server"}
                            </button>
                        </details>
                    </section>
                );
            })}
            <div className="actions">
                <button onClick={onAdd}>
                    <Icon name="add" />
                    Add a server
                </button>
                {current && (
                    <button data-focus="accounts:sign-out" onClick={onSignOut}>
                        Sign out
                    </button>
                )}
            </div>
        </section>
    );
}
export function Confirmation({
    question,
    note = "The server library and other browser installations are unchanged.",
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
            <p>{note}</p>
            {error && <p role="alert">{error}</p>}
            <div className="actions">
                <button aria-disabled={busy} onClick={cancel}>
                    Cancel
                </button>
                <button
                    aria-disabled={busy}
                    onClick={() => {
                        if (!busy) onConfirm();
                    }}
                >
                    {busy ? "Removing…" : (action ?? "Remove")}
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
                    ? "Choose your server"
                    : offered
                      ? "Your server"
                      : "Connect to your server"}
            </h1>
            {remembered.length > 0 && (
                <section className="server-cards" aria-label="Your servers">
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
                <section className="server-cards" aria-label="Your server">
                    {remembered.length > 0 && <h2>Your server</h2>}
                    <button
                        data-autofocus={
                            (!remembered.length && !typing) || undefined
                        }
                        aria-disabled={busy}
                        onClick={() => {
                            if (!busy) onSubmit(offered.url);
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
                <p role="status">Looking for your server…</p>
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
                        Server address
                    </label>
                    <input
                        data-autofocus
                        id="server"
                        inputMode="url"
                        autoComplete="url"
                        autoCapitalize="none"
                        spellCheck={false}
                        placeholder="Server address"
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
                            Type your server's address, like
                            jellyfin.example.com.
                        </p>
                    )}
                    <button className="primary" aria-disabled={busy}>
                        {busy ? "Connecting…" : "Connect"}
                    </button>
                </form>
            ) : (
                <button className="link" onClick={() => setTyping(true)}>
                    Type an address
                </button>
            )}
            {onAccounts && (
                <button className="secondary" onClick={onAccounts}>
                    Remembered accounts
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
            () => alive.current && setEnabled(false),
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
                            "The server returned an invalid Quick Connect code.",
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
                } else
                    setQuickError(
                        e instanceof Error
                            ? e.message
                            : "Quick Connect could not connect.",
                    );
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
                Use a password
            </button>
        );
    return (
        <section className="signin" ref={page}>
            <Wall server={client.server} accounts={accounts} />
            <h1>Sign in</h1>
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
                                    : "Getting a code"
                            }
                        >
                            {code || "Getting a code…"}
                        </output>
                        {code && (
                            <ApprovalQR
                                server={client.server.url}
                                code={code}
                            />
                        )}
                    </div>
                    <p>
                        Enter this code where you are signed in already: in
                        Pictureshow under Settings → Account, in another
                        Jellyfin app under your profile, or at{" "}
                        {client.server.url}.
                    </p>
                    <p className="sr-only" role="status">
                        {spoken
                            ? `${renewed ? "New code. The old code expired. " : ""}${spoken}`
                            : ""}
                    </p>
                    {!quickError && (
                        <p>
                            {renewed
                                ? "The previous code expired. Use the new code."
                                : "Waiting for approval."}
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
                                Retry Quick Connect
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
                            Username
                        </label>
                        <input
                            data-autofocus={!initialUsername || undefined}
                            id="username"
                            placeholder="Username"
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
                                Enter your username.
                            </p>
                        )}
                        {picked !== undefined && picked === username && (
                            <p className="signing-in-as" id="signing-in-as">
                                Signing in as <strong>{picked}</strong>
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
                                    Not you?
                                </button>
                            </p>
                        )}
                        <label htmlFor="password" className="sr-only">
                            Password
                        </label>
                        <div className="password-field">
                            <input
                                data-autofocus={!!initialUsername || undefined}
                                id="password"
                                placeholder="Password"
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
                                    shown ? "Hide password" : "Show password"
                                }
                                onClick={() => setShown(!shown)}
                            >
                                <Icon name="eye" />
                            </button>
                        </div>
                        <button className="primary" aria-disabled={busy}>
                            {busy ? "Signing in…" : "Sign in"}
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
                            Quick Connect
                        </button>
                    ) : (
                        <p className="muted">
                            {enabled === undefined
                                ? ""
                                : "Quick Connect is off on this server."}
                        </p>
                    )}
                    {users.length > 0 && (
                        <section className="user-picker">
                            <h2>Or choose your name</h2>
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
                                        className="link show-all"
                                        onClick={() => {
                                            // This button goes away; keep focus where the
                                            // list grew, on the first newly shown user.
                                            flushSync(() => setAllUsers(true));
                                            document
                                                .querySelector<HTMLElement>(
                                                    ".user-picker button[data-user-index='8']",
                                                )
                                                ?.focus();
                                        }}
                                    >
                                        Show all {users.length} users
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
            aria-label="Scan to approve with Quick Connect"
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
