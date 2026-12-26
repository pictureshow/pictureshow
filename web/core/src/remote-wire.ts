/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { normalizedId, type RemoteTarget } from "./remote-targets";
import { counted, tr } from "./words";

export const REMOTE_TEXT_LIMIT = 256;
const REMOTE_MESSAGE_LIMIT = 65_536;
const REMOTE_ITEM_LIMIT = 1_000;
export const REMOTE_PLAY_ITEM_LIMIT = 175;

const MIN_I64 = -9223372036854775808n;
const MAX_I64 = 9223372036854775807n;

export const RemoteNavigationCommands = [
    "MoveUp",
    "MoveDown",
    "MoveLeft",
    "MoveRight",
    "Select",
    "Back",
    "GoHome",
] as const;

export const RemoteTrackCommands = [
    "SetAudioStreamIndex",
    "SetSubtitleStreamIndex",
] as const;

export const RemoteVolumeCommands = [
    "SetVolume",
    "VolumeUp",
    "VolumeDown",
    "Mute",
    "Unmute",
    "ToggleMute",
] as const;

export function remoteAdvertisedCommands(fixedVolume: boolean): string[] {
    return [
        ...RemoteNavigationCommands,
        "SendString",
        ...RemoteTrackCommands,
        ...(fixedVolume ? [] : RemoteVolumeCommands),
    ];
}

export function remoteCapabilitiesBody(
    enabled: boolean,
    commands: string[],
): {
    PlayableMediaTypes: string[];
    SupportedCommands: string[];
    SupportsMediaControl: boolean;
    SupportsPersistentIdentifier: boolean;
} {
    return {
        PlayableMediaTypes: enabled ? ["Video"] : [],
        SupportedCommands: enabled ? [...commands] : [],
        SupportsMediaControl: enabled,
        SupportsPersistentIdentifier: true,
    };
}

export type RemoteCommand = {
    op: string;
    items?: string[];
    ticks?: string | number | bigint | null;
    index?: number | null;
    level?: number | null;
    name?: string | null;
    text?: string | null;
};

export type RemoteRequest = {
    method: string;
    path: string;
    query: Record<string, string>;
    body: Record<string, unknown> | null;
};

export type RemoteCap = {
    sent: number;
    total: number;
};

export type RemoteWire = {
    request: RemoteRequest | null;
    rejection: string | null;
    capped: RemoteCap | null;
};

export function remoteCapNote(cap: RemoteCap): string {
    // For translators: how many titles of a long list go to the TV: "Sending 200 of 1,000 to the TV…"
    return tr("Sending {sent} of {total} to the TV…", {
        sent: counted(cap.sent),
        total: counted(cap.total),
    });
}

const PlayCommands: Record<string, string> = {
    "play-now": "PlayNow",
    "play-next": "PlayNext",
    "add-to-queue": "PlayLast",
};

const PlaystateCommands: Record<string, string> = {
    pause: "Pause",
    play: "Unpause",
    stop: "Stop",
    next: "NextTrack",
    previous: "PreviousTrack",
};

function isIsoControl(code: number): boolean {
    return (code >= 0x00 && code <= 0x1f) || (code >= 0x7f && code <= 0x9f);
}

export function remoteTextRejection(text?: string | null): string | null {
    if (text == null || text.trim().length === 0) return "invalid-text";
    if (text.length > REMOTE_TEXT_LIMIT) return "text-too-long";
    for (let i = 0; i < text.length; i++) {
        if (isIsoControl(text.charCodeAt(i))) return "invalid-text";
    }
    return null;
}

function wireReject(rejection: string): RemoteWire {
    return { request: null, rejection, capped: null };
}

export function remoteRequest(
    target: Pick<RemoteTarget, "session" | "commands">,
    command: RemoteCommand,
): RemoteWire {
    const base = `Sessions/${target.session}`;
    const general = (
        name: string,
        args: Record<string, string> = {},
    ): RemoteWire => {
        if (!target.commands.includes(name)) return wireReject("unsupported");
        return {
            request: {
                method: "POST",
                path: `${base}/Command`,
                query: {},
                body: { Name: name, Arguments: args },
            },
            rejection: null,
            capped: null,
        };
    };

    const play = PlayCommands[command.op];
    if (play) {
        const rawItems = command.items ?? [];
        const all: string[] = [];
        for (const it of rawItems) {
            const norm = normalizedId(it);
            if (!norm) return wireReject("invalid-item");
            all.push(norm);
        }
        if (all.length === 0) return wireReject("invalid-item");
        const ticks = command.ticks != null ? BigInt(command.ticks) : null;
        if (ticks !== null && ticks < 0n) return wireReject("invalid-ticks");
        if (
            command.op !== "play-now" &&
            (ticks !== null || command.index != null)
        ) {
            return wireReject("invalid-position");
        }
        if (
            command.index != null &&
            (command.index < 0 || command.index >= all.length)
        ) {
            return wireReject("invalid-index");
        }
        const from = Math.max(
            0,
            Math.min(command.index ?? 0, all.length - REMOTE_PLAY_ITEM_LIMIT),
        );
        const items = all.slice(
            from,
            Math.min(all.length, from + REMOTE_PLAY_ITEM_LIMIT),
        );
        const index = command.index != null ? command.index - from : null;
        const query: Record<string, string> = {
            playCommand: play,
            itemIds: items.join(","),
        };
        if (ticks !== null) query.startPositionTicks = ticks.toString();
        if (index !== null) query.startIndex = String(index);
        const capped: RemoteCap | null =
            all.length > items.length
                ? { sent: items.length, total: all.length }
                : null;
        return {
            request: {
                method: "POST",
                path: `${base}/Playing`,
                query,
                body: null,
            },
            rejection: null,
            capped,
        };
    }

    const playstate = PlaystateCommands[command.op];
    if (playstate) {
        return {
            request: {
                method: "POST",
                path: `${base}/Playing/${playstate}`,
                query: {},
                body: null,
            },
            rejection: null,
            capped: null,
        };
    }

    switch (command.op) {
        case "seek": {
            if (command.ticks == null) return wireReject("invalid-ticks");
            const ticks = BigInt(command.ticks);
            if (ticks < 0n) return wireReject("invalid-ticks");
            return {
                request: {
                    method: "POST",
                    path: `${base}/Playing/Seek`,
                    query: { seekPositionTicks: ticks.toString() },
                    body: null,
                },
                rejection: null,
                capped: null,
            };
        }
        case "audio": {
            if (command.index == null || command.index < 0) {
                return wireReject("invalid-index");
            }
            return general("SetAudioStreamIndex", {
                Index: String(command.index),
            });
        }
        case "subtitle": {
            if (command.index == null || command.index < -1) {
                return wireReject("invalid-index");
            }
            return general("SetSubtitleStreamIndex", {
                Index: String(command.index),
            });
        }
        case "volume": {
            if (
                command.level == null ||
                command.level < 0 ||
                command.level > 100
            ) {
                return wireReject("invalid-volume");
            }
            return general("SetVolume", { Volume: String(command.level) });
        }
        case "general": {
            const name = command.name;
            if (
                !name ||
                (!(RemoteNavigationCommands as readonly string[]).includes(
                    name,
                ) &&
                    !(RemoteVolumeCommands as readonly string[]).includes(name))
            ) {
                return wireReject("unsupported");
            }
            return general(name);
        }
        case "text": {
            const rej = remoteTextRejection(command.text);
            if (rej) return wireReject(rej);
            return general("SendString", { String: command.text! });
        }
        default:
            return wireReject("unsupported");
    }
}

export type RemoteInbound = {
    kind: string;
    id: string | null;
    controller: string | null;
    command: string | null;
    items: string[];
    ticks: string | null;
    index: number | null;
    arguments: Record<string, string>;
    keepAliveSeconds: number | null;
    reason: string | null;
};

function inbound(patch: Partial<RemoteInbound> & { kind: string }): RemoteInbound {
    return {
        kind: patch.kind,
        id: patch.id ?? null,
        controller: patch.controller ?? null,
        command: patch.command ?? null,
        items: patch.items ?? [],
        ticks: patch.ticks ?? null,
        index: patch.index ?? null,
        arguments: patch.arguments ?? {},
        keepAliveSeconds: patch.keepAliveSeconds ?? null,
        reason: patch.reason ?? null,
    };
}

function malformed(reason: string): RemoteInbound {
    return inbound({ kind: "malformed", reason });
}

type RawNumberToken = { readonly __rawNumber: string };

function isRawNumber(v: unknown): v is RawNumberToken {
    return (
        typeof v === "object" &&
        v !== null &&
        "__rawNumber" in v &&
        typeof (v as RawNumberToken).__rawNumber === "string"
    );
}

function wholeNumber(v: unknown): bigint | null {
    if (!isRawNumber(v)) return null;
    const raw = v.__rawNumber;
    if (!/^-?\d+$/.test(raw)) return null;
    const n = BigInt(raw);
    return n >= MIN_I64 && n <= MAX_I64 ? n : null;
}

function int32Number(v: unknown): number | null {
    const n = wholeNumber(v);
    if (n === null || n < -2147483648n || n > 2147483647n) return null;
    return Number(n);
}

function textValue(v: unknown): string | null {
    return typeof v === "string" ? v : null;
}

function primitiveContent(v: unknown): string | null {
    if (v === null) return null;
    if (typeof v === "string") return v;
    if (typeof v === "boolean") return String(v);
    if (isRawNumber(v)) return v.__rawNumber;
    return null;
}

function isPlainObject(v: unknown): v is Record<string, unknown> {
    return (
        typeof v === "object" &&
        v !== null &&
        !Array.isArray(v) &&
        !isRawNumber(v)
    );
}

export function parseRemoteMessage(text: string): RemoteInbound {
    if (text.length > REMOTE_MESSAGE_LIMIT) return malformed("oversize");
    let root: unknown;
    try {
        // Preserve raw JSON number tokens so 64-bit ticks and floats vs ints match Kotlin exactly.
        root = (
            JSON.parse as (
                t: string,
                reviver: (
                    k: string,
                    v: unknown,
                    ctx?: { source?: string },
                ) => unknown,
            ) => unknown
        )(text, (_k, v, ctx) =>
            typeof v === "number" && ctx?.source !== undefined
                ? ({ __rawNumber: ctx.source } satisfies RawNumberToken)
                : v,
        );
    } catch {
        return malformed("not-json");
    }
    if (!isPlainObject(root)) return malformed("not-an-object");
    const type = textValue(root.MessageType);
    if (type === null) return malformed("no-type");
    const rawId = textValue(root.MessageId);
    const id = rawId && rawId.trim().length > 0 ? rawId : null;
    const data = root.Data;

    switch (type) {
        case "ForceKeepAlive": {
            const seconds = int32Number(data);
            if (seconds === null || seconds < 1 || seconds > 3600) {
                return malformed("bad-keepalive");
            }
            return inbound({
                kind: "keepalive",
                id,
                keepAliveSeconds: seconds,
            });
        }
        case "Play": {
            if (!isPlainObject(data)) return malformed("no-data");
            const command = textValue(data.PlayCommand);
            if (command === null) return malformed("no-command");
            if (!Array.isArray(data.ItemIds)) return malformed("no-items");
            if (
                data.ItemIds.length === 0 ||
                data.ItemIds.length > REMOTE_ITEM_LIMIT
            ) {
                return malformed("bad-items");
            }
            const items: string[] = [];
            for (const entry of data.ItemIds) {
                const norm = normalizedId(textValue(entry));
                if (!norm) return malformed("bad-items");
                items.push(norm);
            }
            let ticks: string | null = null;
            if (data.StartPositionTicks !== undefined) {
                const n = wholeNumber(data.StartPositionTicks);
                if (n === null || n < 0n) return malformed("bad-ticks");
                ticks = n.toString();
            }
            let index: number | null = null;
            if (data.StartIndex !== undefined) {
                const n = wholeNumber(data.StartIndex);
                if (n === null || n < 0n || n >= BigInt(items.length)) {
                    return malformed("bad-index");
                }
                index = Number(n);
            }
            return inbound({
                kind: "play",
                id,
                controller: normalizedId(textValue(data.ControllingUserId)),
                command,
                items,
                ticks,
                index,
            });
        }
        case "Playstate": {
            if (!isPlainObject(data)) return malformed("no-data");
            const command = textValue(data.Command);
            if (command === null) return malformed("no-command");
            let ticks: string | null = null;
            if (data.SeekPositionTicks !== undefined) {
                const n = wholeNumber(data.SeekPositionTicks);
                if (n === null) return malformed("bad-ticks");
                ticks = n.toString();
            }
            return inbound({
                kind: "playstate",
                id,
                controller: normalizedId(textValue(data.ControllingUserId)),
                command,
                ticks,
            });
        }
        case "GeneralCommand": {
            if (!isPlainObject(data)) return malformed("no-data");
            const name = textValue(data.Name);
            if (name === null) return malformed("no-command");
            const args: Record<string, string> = {};
            if (isPlainObject(data.Arguments)) {
                for (const [k, v] of Object.entries(data.Arguments)) {
                    const str = primitiveContent(v);
                    if (str === null) return malformed("bad-arguments");
                    args[k] = str;
                }
            }
            return inbound({
                kind: "general",
                id,
                controller: normalizedId(textValue(data.ControllingUserId)),
                command: name,
                arguments: args,
            });
        }
        default:
            return inbound({ kind: "ignored", id, command: type });
    }
}
