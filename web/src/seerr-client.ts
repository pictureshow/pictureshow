/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr, type Account, type Jellyfin } from "@pictureshow/core";
import { accountKey, readSaved } from "./accounts";
import {
    encodeSeerrQuery,
    normalizeSeerrUrl,
    seerrAuthHeaders,
    seerrCanRequest,
    seerrError,
    seerrLinkedUser,
    seerrMovieRequestable,
    seerrRequestDisplay,
    seerrSelectableSeasons,
    type SeerrError,
    type SeerrMode,
    type SeerrRequest,
    type SeerrSecret,
    type SeerrTitle,
    type SeerrUser,
} from "../core/src/seerr";

function errorMessage(reason: SeerrError): string {
    switch (reason) {
        case "ADDRESS":
            return tr("Enter the address of your Seerr server.");
        case "UNREACHABLE":
            return tr(
                "Can't reach Seerr. Check the address and whether the server allows this browser to connect.",
            );
        case "PASSWORD":
            return tr("Seerr didn't accept that Jellyfin username and password.");
        case "API_KEY":
            return tr("Check the Seerr API key.");
        case "EXPIRED":
            return tr("Sign in to Seerr again.");
        case "PERMISSION":
            return tr("You don't have permission to request this title.");
        case "QUOTA":
            return tr("You've reached your request limit on Seerr. Try again later.");
        case "ALREADY_REQUESTED":
            return tr("This is already requested or available.");
        case "BLOCKED":
            return tr("This title is blocked on your request server.");
        case "NOT_LINKED":
            return tr("Your Jellyfin account isn't linked in Seerr.");
        case "SERVER":
            return tr("Seerr couldn't complete this request.");
        case "STORAGE":
            return tr(
                "Couldn't open secure storage. Use HTTPS and allow this site to store data.",
            );
    }
}
class RequestError extends Error {
    constructor(readonly reason: SeerrError) {
        super(errorMessage(reason));
    }
}

type Connection = {
    address: string;
    mode: SeerrMode;
    secret: SeerrSecret;
    user: SeerrUser;
};
type Stored = {
    key: CryptoKey;
    iv: Uint8Array<ArrayBuffer>;
    data: ArrayBuffer;
};
const bytes = new TextEncoder();
const versions = new Map<string, number>();
function version(key: string) {
    return versions.get(key) ?? 0;
}

// A non-exportable device key and its encrypted record are replaced together.
// Bind the address, viewer, mode and credential to one account.
async function storage<T>(
    action: (store: IDBObjectStore) => IDBRequest<T>,
    write = false,
): Promise<T> {
    try {
        const db = await new Promise<IDBDatabase>((resolve, reject) => {
            const open = indexedDB.open("pictureshow.requests", 1);
            open.onupgradeneeded = () =>
                open.result.createObjectStore("connections");
            open.onsuccess = () => resolve(open.result);
            open.onerror = open.onblocked = () => reject();
        });
        try {
            return await new Promise<T>((resolve, reject) => {
                const tx = db.transaction(
                    "connections",
                    write ? "readwrite" : "readonly",
                );
                tx.onabort = () => reject();
                const request = action(tx.objectStore("connections"));
                tx.oncomplete = () => resolve(request.result);
            });
        } finally {
            db.close();
        }
    } catch (error) {
        if (error instanceof RequestError) throw error;
        throw new RequestError("STORAGE");
    }
}
async function encrypt(account: string, config: Connection): Promise<Stored> {
    try {
        const key = await crypto.subtle.generateKey(
            { name: "AES-GCM", length: 256 },
            false,
            ["encrypt", "decrypt"],
        );
        const iv = crypto.getRandomValues(new Uint8Array(12));
        const data = await crypto.subtle.encrypt(
            { name: "AES-GCM", iv, additionalData: bytes.encode(account) },
            key,
            bytes.encode(JSON.stringify(config)),
        );
        return { key, iv, data };
    } catch {
        throw new RequestError("STORAGE");
    }
}
async function restore(account: string): Promise<Connection | null> {
    const record: Stored | undefined = await storage((s) => s.get(account));
    if (!record) return null;
    try {
        const data = await crypto.subtle.decrypt(
            {
                name: "AES-GCM",
                iv: record.iv,
                additionalData: bytes.encode(account),
            },
            record.key,
            record.data,
        );
        const config: Connection = JSON.parse(new TextDecoder().decode(data));
        if (
            !positive(config.user.id) ||
            normalizeSeerrUrl(config.address) !== config.address ||
            !["JELLYFIN", "API_KEY"].includes(config.mode)
        )
            throw new Error();
        return config;
    } catch {
        throw new RequestError("STORAGE");
    }
}
export async function forgetRequests(account: Account): Promise<void> {
    const key = accountKey(account);
    versions.set(key, version(key) + 1);
    await storage((s) => s.delete(key), true);
}
function positive(v: number) {
    return Number.isSafeInteger(v) && v > 0;
}
function titleType(type?: string) {
    return type === "movie" || type === "tv";
}
function pageNumber(n: number) {
    return positive(n) ? n : 1;
}

// Cookies belong to the browser, so keep the identity check and operation
// together across open tabs. A password is sent only to auth/jellyfin.
const queues = new Map<string, Promise<void>>();
async function exclusive<T>(url: string, run: () => Promise<T>): Promise<T> {
    const name = "pictureshow.requests." + new URL(url).hostname;
    if (navigator.locks) return await navigator.locks.request(name, run);
    const action = (queues.get(name) ?? Promise.resolve()).then(run);
    const tail = action.then(
        () => {},
        () => {},
    );
    queues.set(name, tail);
    void tail.then(() => {
        if (queues.get(name) === tail) queues.delete(name);
    });
    return action;
}
type Page<T> = { results: T[]; pageInfo?: { results: number } };
type OwnRequest = SeerrRequest & { requestedBy?: { id: number } };

export class RequestsClient {
    private readonly account: Account;
    private readonly key: string;
    private generation: number;
    private active: Connection | null = null;
    private loading?: Promise<void>;
    constructor(client: Jellyfin) {
        this.account = client.account!;
        this.key = accountKey(this.account);
        this.generation = version(this.key);
    }
    get user() {
        return this.generation === version(this.key)
            ? (this.active?.user ?? null)
            : null;
    }
    get address() {
        return this.user ? this.active!.address : "";
    }
    private check() {
        if (
            this.generation !== version(this.key) ||
            !readSaved().accounts.some(
                (a) =>
                    accountKey(a) === this.key &&
                    a.accessToken === this.account.accessToken,
            )
        )
            throw new RequestError("EXPIRED");
    }
    ready(): Promise<void> {
        const started = this.generation;
        return (this.loading ??= restore(this.key).then((config) => {
            if (started !== this.generation || this.active) return;
            this.check();
            this.active = config;
        }));
    }
    async disconnect() {
        this.active = null;
        const deletion = forgetRequests(this.account);
        await deletion;
        this.generation = version(this.key);
        this.loading = Promise.resolve();
    }
    private async raw<T>(
        config: Connection,
        path: string,
        body?: unknown,
        lookup = false,
    ): Promise<T> {
        this.check();
        const login = path === "auth/jellyfin";
        if (lookup && !path.startsWith("user?"))
            throw new RequestError("NOT_LINKED");
        if (
            config.mode === "API_KEY" &&
            (!config.secret.apiKey || (!lookup && !positive(config.user.id)))
        )
            throw new RequestError("NOT_LINKED");
        const headers = new Headers(
            seerrAuthHeaders(
                config.mode,
                config.secret,
                config.user.id,
                lookup,
            ),
        );
        if (body) headers.set("Content-Type", "application/json");
        let result: Response, text: string;
        try {
            result = await fetch(config.address + "/api/v1/" + path, {
                method: body ? "POST" : "GET",
                body: body ? JSON.stringify(body) : undefined,
                headers,
                credentials: config.mode === "API_KEY" ? "omit" : "include",
                redirect: "error",
                cache: "no-store",
                referrerPolicy: "no-referrer",
                signal: AbortSignal.timeout(15000),
            });
            text = await result.text();
        } catch {
            if (path === "request" && body)
                throw new Error(
                    tr(
                        "Seerr didn't answer. Check My requests before trying again.",
                    ),
                );
            throw new RequestError("UNREACHABLE");
        }
        this.check();
        if (!result.ok || result.status === 202)
            throw new RequestError(
                seerrError(result.status, text, login, lookup),
            );
        try {
            const value = JSON.parse(text);
            if (!value || typeof value !== "object") throw new Error();
            return value;
        } catch {
            throw new RequestError("SERVER");
        }
    }
    private async verify(config: Connection) {
        const me = await this.raw<SeerrUser>(config, "auth/me");
        if (
            !positive(me.id) ||
            me.id !== config.user.id ||
            (me.jellyfinUserId && !seerrLinkedUser([me], this.account.user.Id))
        )
            throw new RequestError("NOT_LINKED");
        config.user = me;
    }
    private async login(config: Connection, renew = false) {
        const { username, password } = config.secret;
        try {
            const user = await this.raw<SeerrUser>(config, "auth/jellyfin", {
                username,
                password,
            });
            if (!positive(user.id) || (renew && user.id !== config.user.id))
                throw new RequestError("NOT_LINKED");
            config.user = user;
            await this.verify(config);
        } catch (error) {
            if (error instanceof RequestError) {
                if (renew && error.reason === "PASSWORD")
                    throw new RequestError("EXPIRED");
                if (["EXPIRED", "PERMISSION"].includes(error.reason))
                    throw new Error(
                        tr(
                            "Seerr couldn't keep you signed in. Allow cookies for Seerr or use an API key.",
                        ),
                    );
            }
            throw error;
        }
    }
    async connect(
        address: string,
        mode: SeerrMode,
        username: string,
        secret: string,
    ) {
        try {
            address = normalizeSeerrUrl(address);
        } catch {
            throw new RequestError("ADDRESS");
        }
        const started = this.generation;
        const config: Connection = {
            address,
            mode,
            user: { id: 0 },
            secret:
                mode === "JELLYFIN"
                    ? { username: username.trim(), password: secret }
                    : { apiKey: secret.trim() },
        };
        if (mode === "JELLYFIN") {
            if (!config.secret.username || !secret)
                throw new RequestError("PASSWORD");
            await exclusive(address, () => this.login(config));
        } else {
            if (!config.secret.apiKey || /[^\x20-\x7e]/.test(secret))
                throw new RequestError("API_KEY");
            let skip = 0;
            while (true) {
                const users = await this.raw<Page<SeerrUser>>(
                    config,
                    "user?take=100&skip=" + skip,
                    undefined,
                    true,
                );
                if (!Array.isArray(users.results))
                    throw new RequestError("SERVER");
                const match = seerrLinkedUser(
                    users.results,
                    this.account.user.Id,
                );
                if (match && positive(match.id)) {
                    config.user = match;
                    break;
                }
                skip += users.results.length;
                if (
                    !users.results.length ||
                    skip >= (users.pageInfo?.results ?? 0)
                )
                    throw new RequestError("NOT_LINKED");
            }
            await this.verify(config);
        }
        const sealed = await encrypt(this.key, config);
        const current = () => {
            this.check();
            if (started !== this.generation) throw new RequestError("EXPIRED");
        };
        await storage((store) => {
            current();
            return store.put(sealed, this.key);
        }, true);
        current();
        this.active = config;
        this.loading = Promise.resolve();
    }
    private async call<T>(path: string, body?: unknown): Promise<T> {
        const config = this.active;
        if (!config) throw new RequestError("EXPIRED");
        const send = () => {
            if (this.active !== config) throw new RequestError("EXPIRED");
            return this.raw<T>(config, path, body);
        };
        if (config.mode === "API_KEY") {
            if (body) await this.verify(config);
            return send();
        }
        return exclusive(config.address, async () => {
            if (this.active !== config) throw new RequestError("EXPIRED");
            let renewed = false;
            try {
                await this.verify(config);
            } catch (error) {
                if (
                    !(error instanceof RequestError) ||
                    !["EXPIRED", "PERMISSION", "NOT_LINKED"].includes(
                        error.reason,
                    )
                )
                    throw error;
                await this.login(config, true);
                renewed = true;
            }
            try {
                return await send();
            } catch (error) {
                if (
                    renewed ||
                    !(error instanceof RequestError) ||
                    !["EXPIRED", "PERMISSION"].includes(error.reason)
                )
                    throw error;
                try {
                    await this.verify(config);
                } catch (check) {
                    if (
                        !(check instanceof RequestError) ||
                        !["EXPIRED", "PERMISSION"].includes(check.reason)
                    )
                        throw check;
                    await this.login(config, true);
                    return send();
                }
                throw error;
            }
        });
    }
    private async titles(path: string) {
        const { results } = await this.call<Page<SeerrTitle>>(path);
        if (!Array.isArray(results)) throw new RequestError("SERVER");
        return results.filter((t) => titleType(t.mediaType) && positive(t.id));
    }
    trending(page: number) {
        return this.titles("discover/trending?page=" + pageNumber(page));
    }
    search(term: string, page: number) {
        return this.titles(
            "search?query=" +
                encodeSeerrQuery(term.trim()) +
                "&page=" +
                pageNumber(page),
        );
    }
    async detail(type: string, id: number): Promise<SeerrTitle> {
        if (!titleType(type) || !positive(id)) throw new RequestError("SERVER");
        const title = await this.call<SeerrTitle>(type + "/" + id);
        if (title.id !== id) throw new RequestError("SERVER");
        return { ...title, mediaType: type };
    }
    async mine(page: number) {
        const viewer = this.user?.id;
        if (!viewer) throw new RequestError("EXPIRED");
        const { results } = await this.call<Page<OwnRequest>>(
            "request?take=20&skip=" +
                (pageNumber(page) - 1) * 20 +
                "&filter=all&sort=added&requestedBy=" +
                viewer,
        );
        if (!Array.isArray(results)) throw new RequestError("SERVER");
        const mine = results.filter(
            (r) =>
                (!r.requestedBy || r.requestedBy.id === viewer) &&
                titleType(r.type) &&
                positive(r.media?.tmdbId ?? 0),
        );
        return Promise.all(
            mine.map(async (r) => {
                const id = r.media.tmdbId!;
                const title = await this.detail(r.type, id).catch(() => ({
                    id,
                    mediaType: r.type,
                    // For translators: fallback label for a Seerr request when its title could not be loaded.
                    title: tr("Request #{id}", { id: r.id }),
                }));
                return {
                    title,
                    status: seerrRequestDisplay(r),
                };
            }),
        );
    }
    async request(title: SeerrTitle, seasons: number[]): Promise<unknown> {
        const mediaType = title.mediaType;
        if (!titleType(mediaType) || !positive(title.id))
            throw new RequestError("SERVER");
        if (!this.user) throw new RequestError("EXPIRED");
        if (!seerrCanRequest(this.user.permissions ?? 0, mediaType))
            throw new RequestError("PERMISSION");
        const payload = { mediaType, mediaId: title.id };
        if (mediaType === "movie") {
            if (!seerrMovieRequestable(title))
                throw new RequestError("ALREADY_REQUESTED");
            return this.call("request", payload);
        }
        const selectable = seerrSelectableSeasons(title);
        if (!seasons.length)
            throw new Error(tr("Choose the seasons to request."));
        if (seasons.some((s) => !selectable.includes(s)))
            throw new RequestError("ALREADY_REQUESTED");
        return this.call("request", {
            ...payload,
            seasons: selectable.filter((s) => seasons.includes(s)),
        });
    }
}
