/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { useEffect, useSyncExternalStore } from "react";
import {
    ClientError,
    encode,
    tr,
    type Account,
    type Jellyfin,
} from "@pictureshow/core";
import {
    HomePreferencesStore,
    normalizeHomePreferences,
    type HomePreferences,
    type HomePreferencesRead,
} from "../core/src/home-editor";
import { accountKey, readSaved } from "./accounts";

const storageKey = (account: Account) =>
    "pictureshow.home.v1:" + accountKey(account);
const oldKey = (account: Account) =>
    "pictureshow.home.v1:" +
    JSON.stringify([account.server.url, account.user.Id]);

export function forgetHomePreferences(account: Account) {
    localStorage.removeItem(storageKey(account));
    localStorage.removeItem(oldKey(account));
}

type Snapshot = {
    prefs: Required<HomePreferences>;
    ready: boolean;
    saving: boolean;
    status: string | null;
    retrySave: boolean;
};

function localCopy(account: Account) {
    try {
        const saved = localStorage.getItem(storageKey(account));
        const data = saved ? JSON.parse(saved) : null;
        const prefs = saved
            ? data.preferences
            : JSON.parse(localStorage.getItem(oldKey(account)) ?? "{}");
        return {
            prefs: normalizeHomePreferences(prefs),
            pending: data?.pending === true,
        };
    } catch {
        // The server can still supply the layout. A failed cache write is
        // surfaced by HomePreferencesStore even when the initial read failed.
        return { prefs: normalizeHomePreferences(), pending: false };
    }
}

// One queue per signed-in client. A save can outlive its editor or library.
function createSession(client: Jellyfin) {
    const account = client.account!;
    const key = accountKey(account);
    const path =
        "DisplayPreferences/usersettings?userId=" +
        encode(account.user.Id) +
        "&client=pictureshow";
    const listeners = new Set<() => void>();
    let state: Snapshot = {
        prefs: localCopy(account).prefs,
        ready: false,
        saving: false,
        status: null,
        retrySave: false,
    };
    let started = false;
    let outstanding = 0;
    let expired: ClientError | undefined;
    function publish(next: Snapshot) {
        state = next;
        listeners.forEach((listener) => listener());
    }
    function checkSession() {
        // Don't recreate a layout if a late response arrives after sign-out,
        // including a sign-out from another tab.
        if (
            expired ||
            !readSaved().accounts.some(
                (a) =>
                    accountKey(a) === key &&
                    a.accessToken === account.accessToken,
            )
        )
            // Not shown: internal abort caught by HomePreferencesStore.
            throw new Error("The account has changed.");
    }

    const store = new HomePreferencesStore(
        {
            async displayPreferences() {
                const doc = await client.request<Record<string, unknown>>(
                    path,
                    undefined,
                    "GET",
                    false,
                    undefined,
                    5000,
                );
                if (!doc || typeof doc !== "object" || Array.isArray(doc))
                    throw new Error(
                        // Not shown: caught by HomePreferencesStore, which reports its own status.
                        "The server returned unreadable preferences.",
                    );
                return doc;
            },
            async saveDisplayPreferences(doc) {
                checkSession();
                await client.request(
                    path,
                    doc,
                    "POST",
                    false,
                    undefined,
                    10000,
                );
            },
        },
        {
            async load() {
                const { prefs, pending } = localCopy(account);
                return {
                    accounts: [key],
                    homePreferences: { [key]: prefs },
                    pendingHomePreferences: new Set(pending ? [key] : []),
                };
            },
            async saveHomePreferences(_, preferences, pending) {
                checkSession();
                localStorage.setItem(
                    storageKey(account),
                    JSON.stringify({ preferences, pending }),
                );
                // Reflect the durable choice without waiting for the network.
                if (pending)
                    publish({
                        ...state,
                        prefs: preferences,
                        retrySave: false,
                        status: null,
                    });
            },
            async expire() {
                expired = new ClientError(
                    "EXPIRED",
                    tr("This saved sign-in has expired. Sign in again."),
                );
            },
        },
    );

    async function apply(operation: Promise<HomePreferencesRead>) {
        outstanding++;
        try {
            const { preferences, status, retrySave } = await operation;
            publish({
                prefs: preferences,
                status,
                retrySave,
                ready: true,
                saving: outstanding > 1,
            });
        } catch {
            publish({
                ...state,
                ready: true,
                status: tr("Could not update Home. Try again."),
                saving: outstanding > 1,
            });
        } finally {
            outstanding--;
        }
    }
    function change(
        transform: (p: Required<HomePreferences>) => HomePreferences,
    ) {
        if (!state.ready || expired) return;
        publish({ ...state, saving: true, status: null, retrySave: false });
        void apply(store.change(key, transform));
    }

    /** The same, for a change whose caller must know what was kept. */
    async function changeNow(
        transform: (p: Required<HomePreferences>) => HomePreferences,
    ) {
        if (expired) throw expired;
        publish({ ...state, saving: true, status: null, retrySave: false });
        const operation = store.change(key, transform);
        void apply(operation);
        return (await operation).preferences;
    }

    return {
        subscribe(listener: () => void) {
            listeners.add(listener);
            if (!started) {
                started = true;
                void apply(store.read(key));
            }
            return () => {
                listeners.delete(listener);
            };
        },
        snapshot: () => state,
        expired: () => expired,
        change,
        changeNow,
        retry: () => change((p) => p),
    };
}

const sessions = new WeakMap<Jellyfin, ReturnType<typeof createSession>>();
function sessionFor(client: Jellyfin) {
    let session = sessions.get(client);
    if (!session) {
        session = createSession(client);
        sessions.set(client, session);
    }
    return session;
}
/** As far as this browser knows them; a page that shows them follows them with the hook. */
export const homePreferences = (client: Jellyfin) =>
    sessionFor(client).snapshot().prefs;
export const changeHomePreferences = (
    client: Jellyfin,
    transform: (p: Required<HomePreferences>) => HomePreferences,
) => sessionFor(client).changeNow(transform);
export function useHomePreferences(
    client: Jellyfin,
    onError?: (error: unknown) => void,
) {
    const session = sessionFor(client);
    const state = useSyncExternalStore(session.subscribe, session.snapshot);
    const error = session.expired();
    useEffect(() => {
        if (error) onError?.(error);
    }, [error, onError]);
    return { ...state, change: session.change, retry: session.retry };
}
