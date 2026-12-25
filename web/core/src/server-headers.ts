/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { addressCandidates } from "./index";
import { tr, trn } from "./words";

export type CustomHeader = {
    name: string;
    value: string;
};

export type HeaderValidationError =
    | "EMPTY_NAME"
    | "INVALID_NAME"
    | "RESERVED_NAME"
    | "EMPTY_VALUE"
    | "INVALID_VALUE"
    | "TOO_MANY";

export type HeaderValidationResult =
    | { valid: true; header: CustomHeader }
    | { valid: false; error: HeaderValidationError; message: string };

export const MAX_CUSTOM_HEADERS_PER_SERVER = 16;
const MAX_HEADER_NAME_LENGTH = 128;
const MAX_HEADER_VALUE_LENGTH = 4096;

// RFC 9110 tchar characters, with ' and ` escaped so words.py doesn't read them as string quotes.
const HEADER_NAME_TOKEN = /^[!#$%&\x27*+\-.^_\x60|~0-9A-Za-z]+$/;

const RESERVED_CUSTOM_HEADERS = new Set([
    "authorization",
    "x-emby-authorization",
    "x-emby-token",
    "x-mediabrowser-token",
    "host",
    "content-length",
    "transfer-encoding",
    "connection",
    "upgrade",
    "sec-websocket-key",
    "sec-websocket-version",
    "sec-websocket-extensions",
    "sec-websocket-accept",
    "range",
    "if-range",
]);

export function redactCustomHeader(header: CustomHeader): string {
    // Not shown: for logs.
    return `CustomHeader(name=${header.name}, value=<redacted>)`;
}

export function isReservedCustomHeader(name: string): boolean {
    return RESERVED_CUSTOM_HEADERS.has(name.trim().toLowerCase());
}

export function isSendableHeaderValue(value: string): boolean {
    for (let i = 0; i < value.length; i++) {
        const code = value.charCodeAt(i);
        if (code !== 9 && (code < 0x20 || code > 0x7e)) return false;
    }
    return true;
}

export function isSendableCustomHeader(header: CustomHeader): boolean {
    return (
        header.name.length > 0 &&
        HEADER_NAME_TOKEN.test(header.name) &&
        !isReservedCustomHeader(header.name) &&
        isSendableHeaderValue(header.value)
    );
}

export function validateCustomHeader(
    name: string,
    value: string,
    existingCount = 0,
    replacingExisting = false,
): HeaderValidationResult {
    const cleanName = name.trim();
    const cleanValue = value.trim();
    if (!cleanName) {
        return {
            valid: false,
            error: "EMPTY_NAME",
            message: tr("Enter a header name."),
        };
    }
    if (
        cleanName.length > MAX_HEADER_NAME_LENGTH ||
        !HEADER_NAME_TOKEN.test(cleanName)
    ) {
        return {
            valid: false,
            error: "INVALID_NAME",
            message: tr(
                "Header names can only use letters, numbers and standard symbols (no spaces).",
            ),
        };
    }
    if (isReservedCustomHeader(cleanName)) {
        return {
            valid: false,
            error: "RESERVED_NAME",
            message: tr("That header is managed by Pictureshow."),
        };
    }
    if (!cleanValue) {
        return {
            valid: false,
            error: "EMPTY_VALUE",
            message: tr("Enter a header value."),
        };
    }
    if (
        cleanValue.length > MAX_HEADER_VALUE_LENGTH ||
        !isSendableHeaderValue(cleanValue)
    ) {
        return {
            valid: false,
            error: "INVALID_VALUE",
            message: tr(
                "Header values can only use plain letters, numbers and symbols (no accents, smart quotes, non-breaking spaces or line breaks).",
            ),
        };
    }
    if (!replacingExisting && existingCount >= MAX_CUSTOM_HEADERS_PER_SERVER) {
        return {
            valid: false,
            error: "TOO_MANY",
            message: trn(
                MAX_CUSTOM_HEADERS_PER_SERVER,
                "You can save up to {n} custom headers per server.",
                "You can save up to {n} custom headers per server.",
            ),
        };
    }
    return { valid: true, header: { name: cleanName, value: cleanValue } };
}

export function mergeCustomHeader(
    existing: CustomHeader[],
    incoming: CustomHeader,
): CustomHeader[] {
    const index = existing.findIndex(
        (h) => h.name.toLowerCase() === incoming.name.toLowerCase(),
    );
    if (index >= 0) {
        const next = [...existing];
        next[index] = incoming;
        return next;
    }
    return [...existing, incoming];
}

function ipv6Words(text: string, allowIpv4: boolean): number[] | null {
    if (text === "") return [];
    const groups = text.split(":");
    const words: number[] = [];
    for (let i = 0; i < groups.length; i++) {
        const group = groups[i];
        if (allowIpv4 && i === groups.length - 1 && group.includes(".")) {
            const octets = group.split(".");
            if (octets.length !== 4) return null;
            const numbers: number[] = [];
            for (const o of octets) {
                if (!/^\d+$/.test(o) || (o.length > 1 && o.startsWith("0"))) {
                    return null;
                }
                const n = Number(o);
                if (!Number.isInteger(n) || n < 0 || n > 255) return null;
                numbers.push(n);
            }
            words.push((numbers[0] << 8) + numbers[1]);
            words.push((numbers[2] << 8) + numbers[3]);
        } else {
            if (group.length < 1 || group.length > 4 || !/^[0-9a-fA-F]+$/.test(group)) {
                return null;
            }
            words.push(parseInt(group, 16));
        }
    }
    return words;
}

function canonicalIpv6(host: string): string | null {
    if (
        !host.includes(":") ||
        host.length > 45 ||
        !/^[0-9a-fA-F:.]+$/.test(host)
    ) {
        return null;
    }
    const compression = host.indexOf("::");
    let words: number[];
    if (compression === -1) {
        const parsed = ipv6Words(host, true);
        if (!parsed || parsed.length !== 8) return null;
        words = parsed;
    } else {
        if (host.indexOf("::", compression + 2) !== -1) return null;
        const left = ipv6Words(host.slice(0, compression), false);
        const right = ipv6Words(host.slice(compression + 2), true);
        if (!left || !right) return null;
        const omitted = 8 - left.length - right.length;
        if (omitted < 1) return null;
        words = [...left, ...new Array<number>(omitted).fill(0), ...right];
    }
    if (words[5] === 0xffff && words.slice(0, 5).every((w) => w === 0)) {
        return [
            words[6] >> 8,
            words[6] & 0xff,
            words[7] >> 8,
            words[7] & 0xff,
        ].join(".");
    }
    let longest = 1;
    let start = 0;
    let i = 0;
    while (i < words.length) {
        if (words[i] !== 0) {
            i++;
            continue;
        }
        const run = i;
        while (i < words.length && words[i] === 0) i++;
        if (i - run > longest) {
            start = run;
            longest = i - run;
        }
    }
    const hex = (from: number, to: number) =>
        words
            .slice(from, to)
            .map((w) => w.toString(16))
            .join(":");
    return longest === 1
        ? `[${hex(0, words.length)}]`
        : `[${hex(0, start)}::${hex(start + longest, words.length)}]`;
}

function canonicalServerHost(host: string): string | null {
    if (host.includes(":")) {
        const inner =
            host.startsWith("[") && host.endsWith("]")
                ? host.slice(1, -1)
                : host;
        return canonicalIpv6(inner);
    }
    if (!host) return null;
    // Reject forbidden host characters before URL parsing (e.g. spaces, %, #, /, ?, @, [, \, ]).
    if (/[#%/:?@[\\\]]/.test(host)) return null;
    for (let i = 0; i < host.length; i++) {
        if (host.charCodeAt(i) <= 32 || host.charCodeAt(i) === 127) return null;
    }
    let ascii: string;
    try {
        ascii = new URL(`http://${host}`).hostname.toLowerCase();
    } catch {
        return null;
    }
    if (!ascii) return null;
    for (let i = 0; i < ascii.length; i++) {
        const c = ascii.charCodeAt(i);
        if (c < 33 || c > 126 || "#%/:?@[\\]".includes(ascii[i])) return null;
    }
    return ascii;
}

export function serverHeaderOrigin(url: string): string | null {
    const trimmed = url.trim();
    const sep = trimmed.indexOf("://");
    if (sep <= 0) return null;
    const rawScheme = trimmed.slice(0, sep).toLowerCase();
    const scheme =
        rawScheme === "http" || rawScheme === "ws"
            ? "http"
            : rawScheme === "https" || rawScheme === "wss"
              ? "https"
              : null;
    if (!scheme) return null;
    const afterScheme = trimmed.slice(sep + 3);
    const beforePath = afterScheme.split(/[/?#]/, 1)[0];
    const at = beforePath.lastIndexOf("@");
    const authority = at >= 0 ? beforePath.slice(at + 1) : beforePath;
    if (!authority) return null;
    let host: string;
    let portText: string | null;
    if (authority.startsWith("[")) {
        const close = authority.indexOf("]");
        if (close <= 1) return null;
        host = authority.slice(0, close + 1);
        const tail = authority.slice(close + 1);
        if (tail === "") portText = null;
        else if (tail.startsWith(":")) portText = tail.slice(1);
        else return null;
    } else {
        const colon = authority.indexOf(":");
        if (colon < 0) {
            host = authority;
            portText = null;
        } else {
            if (authority.indexOf(":", colon + 1) >= 0) return null;
            host = authority.slice(0, colon);
            portText = authority.slice(colon + 1);
        }
    }
    const canonicalHost = canonicalServerHost(host);
    if (!canonicalHost) return null;
    let port: number | null = null;
    if (portText !== null) {
        if (!/^\d+$/.test(portText)) return null;
        const parsed = Number(portText);
        if (!Number.isInteger(parsed) || parsed < 1 || parsed > 65535) return null;
        port = parsed;
    }
    const defaultPort = scheme === "https" ? 443 : 80;
    return port === null || port === defaultPort
        ? `${scheme}://${canonicalHost}`
        : `${scheme}://${canonicalHost}:${port}`;
}

export type SanitizedHeaders = {
    sendable: CustomHeader[];
    droppedAny: boolean;
};

export function sanitizeSavedHeaders(stored: CustomHeader[]): SanitizedHeaders {
    const sendable = stored.filter(isSendableCustomHeader);
    return { sendable, droppedAny: sendable.length < stored.length };
}

export function secureServerHeaderOrigin(url: string): string | null {
    const origin = serverHeaderOrigin(url);
    return origin?.startsWith("https://") ? origin : null;
}

export function secureHeaderProbeAddress(address: string): string | null {
    const typed = address.trim();
    const secureAddress = typed.includes("://") ? typed : `https://${typed}`;
    if (secureServerHeaderOrigin(secureAddress) === null) return null;
    try {
        const candidates = addressCandidates(secureAddress);
        return candidates.every((c) => secureServerHeaderOrigin(c) !== null)
            ? secureAddress
            : null;
    } catch {
        return null;
    }
}

export function pendingHeaderOrigins(
    address: string,
    fromDiscovery = false,
): Set<string> {
    if (fromDiscovery) return new Set();
    const secureAddress = secureHeaderProbeAddress(address);
    if (!secureAddress) return new Set();
    const origins = new Set<string>();
    for (const candidate of addressCandidates(secureAddress)) {
        const origin = secureServerHeaderOrigin(candidate);
        if (origin) origins.add(origin);
    }
    return origins;
}

export class SignInHeaders {
    readonly origin: string;
    readonly headers: readonly CustomHeader[];

    constructor(origin: string, headers: CustomHeader[]) {
        if (secureServerHeaderOrigin(origin) !== origin) {
            // Not shown: caller contract error.
            throw new Error("Origin must be a canonical HTTPS origin");
        }
        if (headers.length === 0 || !headers.every(isSendableCustomHeader)) {
            // Not shown: caller contract error.
            throw new Error("Headers must be non-empty and sendable");
        }
        this.origin = origin;
        this.headers = headers.map((h) => ({ ...h }));
    }

    matches(serverUrl: string): boolean {
        return this.origin === secureServerHeaderOrigin(serverUrl);
    }
}

export function customHeadersForRequest(
    requestUrl: string,
    headersByOrigin: Record<string, CustomHeader[]>,
): CustomHeader[] {
    const origin = secureServerHeaderOrigin(requestUrl);
    if (!origin) return [];
    return (headersByOrigin[origin] ?? []).filter(isSendableCustomHeader);
}

export function retainedServerHeaderOrigins(
    savedOrigins: Iterable<string>,
    rememberedServers: { url: string }[],
): Set<string> {
    const active = new Set<string>();
    for (const s of rememberedServers) {
        const origin = serverHeaderOrigin(s.url);
        if (origin) active.add(origin);
    }
    const kept = new Set<string>();
    for (const origin of savedOrigins) {
        const canonical = serverHeaderOrigin(origin);
        if (canonical && active.has(canonical)) kept.add(origin);
    }
    return kept;
}
