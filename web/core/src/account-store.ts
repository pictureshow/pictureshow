/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { ClientError } from "./index";
import type { HomePreferences } from "./home-editor";
import type { SignInHeaders } from "./server-headers";
import { tr } from "./words";

export type StoredServer = {
    id: string;
    name: string;
    url: string;
    version: string;
};

export type StoredUser = {
    id: string;
    name: string;
};

export type StoredAccount = {
    server: StoredServer;
    user: StoredUser;
    accessToken: string;
    deviceId?: string;
    expired?: boolean;
    signedOut?: boolean;
};

export function accountKey(account: Pick<StoredAccount, "server" | "user">): string {
    return `${account.server.id}:${account.user.id}`;
}

export type AccountSnapshot = {
    accounts: StoredAccount[];
    currentKey: string | null;
    lastServer?: StoredServer | null;
    recentSearches: Record<string, string[]>;
    homePreferences: Record<string, HomePreferences>;
    pendingHomePreferences: string[];
    showWatched?: Record<string, Record<string, string>>;
    retiredDeviceAccounts: StoredAccount[];
    deviceUpgradeRetryAfter?: Record<string, number>;
};

export interface TextPersistence {
    read(): Promise<string | null>;
    write(value: string): Promise<void>;
    writeSignIn?(value: string, headers: SignInHeaders | null): Promise<void>;
}

function emptySnapshot(): AccountSnapshot {
    return {
        accounts: [],
        currentKey: null,
        lastServer: null,
        recentSearches: {},
        homePreferences: {},
        pendingHomePreferences: [],
        showWatched: {},
        retiredDeviceAccounts: [],
        deviceUpgradeRetryAfter: {},
    };
}

function normalizeSnapshot(raw: Partial<AccountSnapshot>): AccountSnapshot {
    return {
        accounts: (raw.accounts ?? []).map((a) => ({
            ...a,
            expired: Boolean(a.expired),
            signedOut: Boolean(a.signedOut),
        })),
        currentKey: raw.currentKey ?? null,
        lastServer: raw.lastServer ?? null,
        recentSearches: { ...(raw.recentSearches ?? {}) },
        homePreferences: { ...(raw.homePreferences ?? {}) },
        pendingHomePreferences: [...new Set(raw.pendingHomePreferences ?? [])],
        showWatched: { ...(raw.showWatched ?? {}) },
        retiredDeviceAccounts: [...(raw.retiredDeviceAccounts ?? [])],
        deviceUpgradeRetryAfter: { ...(raw.deviceUpgradeRetryAfter ?? {}) },
    };
}

function omitKey<T>(record: Record<string, T> | undefined, key: string): Record<string, T> {
    if (!record) return {};
    const next = { ...record };
    delete next[key];
    return next;
}

export class AccountStore {
    private loaded = false;
    private snapshot: AccountSnapshot = emptySnapshot();
    private queue: Promise<unknown> = Promise.resolve();

    constructor(private persistence: TextPersistence) {}

    private serialize<T>(fn: () => Promise<T>): Promise<T> {
        const run = this.queue.then(fn, fn);
        this.queue = run.then(
            () => undefined,
            () => undefined,
        );
        return run;
    }

    private async loadLocked(): Promise<AccountSnapshot> {
        if (!this.loaded) {
            const raw = await this.persistence.read();
            if (raw) {
                try {
                    this.snapshot = normalizeSnapshot(JSON.parse(raw));
                } catch {
                    this.snapshot = emptySnapshot();
                }
            }
            this.loaded = true;
        }
        return this.snapshot;
    }

    private async update(
        transform: (s: AccountSnapshot) => AccountSnapshot,
    ): Promise<AccountSnapshot> {
        return this.serialize(async () => {
            const before = await this.loadLocked();
            const next = transform(before);
            await this.persistence.write(JSON.stringify(next));
            this.snapshot = next;
            return next;
        });
    }

    load(): Promise<AccountSnapshot> {
        return this.serialize(() => this.loadLocked());
    }

    remember(
        account: StoredAccount,
        headers: SignInHeaders | null = null,
    ): Promise<StoredAccount | null> {
        return this.serialize(async () => {
            if (headers && !headers.matches(account.server.url)) {
                // Not shown: caller contract error.
                throw new Error("Sign-in headers origin mismatch");
            }
            const before = await this.loadLocked();
            const key = accountKey(account);
            const previous =
                before.accounts.find((a) => accountKey(a) === key) ?? null;
            const retired = [...before.retiredDeviceAccounts];
            if (
                previous &&
                previous.accessToken.trim() &&
                previous.accessToken !== account.accessToken &&
                previous.deviceId !== account.deviceId
            ) {
                if (
                    !retired.some(
                        (r) =>
                            accountKey(r) === accountKey(previous) &&
                            r.accessToken === previous.accessToken,
                    )
                ) {
                    retired.push(previous);
                }
            }
            const fresh: StoredAccount = {
                ...account,
                expired: Boolean(account.expired),
                signedOut: Boolean(account.signedOut),
            };
            const next: AccountSnapshot = {
                ...before,
                accounts: [
                    ...before.accounts.filter((a) => accountKey(a) !== key),
                    fresh,
                ],
                currentKey: key,
                retiredDeviceAccounts: retired,
            };
            const encoded = JSON.stringify(next);
            if (this.persistence.writeSignIn) {
                await this.persistence.writeSignIn(encoded, headers);
            } else {
                await this.persistence.write(encoded);
            }
            this.snapshot = next;
            return previous;
        });
    }

    signOutKeepingAccount(key: string): Promise<AccountSnapshot> {
        return this.update((s) => ({
            ...s,
            accounts: s.accounts.map((a) =>
                accountKey(a) === key
                    ? { ...a, accessToken: "", expired: true, signedOut: true }
                    : a,
            ),
            currentKey: s.currentKey === key ? null : s.currentKey,
            recentSearches: omitKey(s.recentSearches, key),
            homePreferences: omitKey(s.homePreferences, key),
            pendingHomePreferences: s.pendingHomePreferences.filter(
                (k) => k !== key,
            ),
            showWatched: omitKey(s.showWatched, key),
            retiredDeviceAccounts: s.retiredDeviceAccounts.filter(
                (a) => accountKey(a) !== key,
            ),
            lastServer:
                s.accounts.find((a) => accountKey(a) === key)?.server ??
                s.lastServer ??
                null,
        }));
    }

    removeAccount(key: string): Promise<AccountSnapshot> {
        return this.update((s) => ({
            ...s,
            accounts: s.accounts.filter((a) => accountKey(a) !== key),
            currentKey: s.currentKey === key ? null : s.currentKey,
            recentSearches: omitKey(s.recentSearches, key),
            homePreferences: omitKey(s.homePreferences, key),
            pendingHomePreferences: s.pendingHomePreferences.filter(
                (k) => k !== key,
            ),
            showWatched: omitKey(s.showWatched, key),
            retiredDeviceAccounts: s.retiredDeviceAccounts.filter(
                (a) => accountKey(a) !== key,
            ),
            lastServer:
                s.accounts.find((a) => accountKey(a) === key)?.server ??
                s.lastServer ??
                null,
        }));
    }
}

export function accessRefusal(signIn: boolean): ClientError {
    return new ClientError(
        "SERVER",
        signIn
            ? tr(
                  "The server turned this account away. It may be outside its allowed viewing hours, or turned off. Ask your server administrator.",
              )
            : tr(
                  "The server didn't allow this for your account. If it has viewing hours, this may be outside them. Ask your server administrator.",
              ),
    );
}
