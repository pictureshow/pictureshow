/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { tr } from "./words";

export function createPlaylistBody(
    name: string,
    viewer: string,
    items: string[],
    isPublic = false,
): {
    Name: string;
    // Not shown: Jellyfin API media type.
    MediaType: "Audio";
    UserId: string;
    Ids: string[];
    IsPublic: boolean;
} {
    return {
        Name: name,
        // Not shown: Jellyfin API media type.
        MediaType: "Audio",
        UserId: viewer,
        Ids: [...items],
        IsPublic: isPublic,
    };
}

export function renamePlaylistBody(name: string): { Name: string } {
    return { Name: name };
}

export type PlaylistEditState = {
    phase: string;
    entries: string[];
    pending: string | null;
    effect: string;
    message: string | null;
};

export type PlaylistEditEvent = {
    op: string;
    edit?: string | null;
    entries?: string[];
};

export function defaultPlaylistEditState(
    partial: Partial<PlaylistEditState> = {},
): PlaylistEditState {
    return {
        phase: partial.phase ?? "idle",
        entries: [...(partial.entries ?? [])],
        pending: partial.pending ?? null,
        effect: partial.effect ?? "none",
        message: partial.message ?? null,
    };
}

function sameList(a: string[], b: string[]): boolean {
    return a.length === b.length && a.every((v, i) => v === b[i]);
}

export function reducePlaylistEdit(
    state: Partial<PlaylistEditState>,
    event: PlaylistEditEvent,
): PlaylistEditState {
    const s = {
        ...defaultPlaylistEditState(state),
        effect: "none",
        message: null as string | null,
    };
    const entries = [...(event.entries ?? [])];
    switch (event.op) {
        case "loaded":
            return { ...s, phase: "idle", entries, pending: null };
        case "submit":
            switch (s.phase) {
                case "unknown":
                    return {
                        ...s,
                        effect: "read-back",
                        message: tr("Checking whether the last change saved."),
                    };
                case "sending":
                case "reading":
                    return {
                        ...s,
                        message: tr("Still saving the last change."),
                    };
                case "read-only":
                    return {
                        ...s,
                        message: tr("You can't edit this playlist."),
                    };
                default:
                    return {
                        ...s,
                        phase: "sending",
                        pending: event.edit ?? null,
                        effect: "send",
                    };
            }
        case "sent":
            return s.phase === "sending"
                ? { ...s, phase: "reading", effect: "read-back" }
                : s;
        case "denied":
            return s.phase === "sending"
                ? {
                      ...s,
                      phase: "idle",
                      pending: null,
                      message: tr("The server didn't allow that change."),
                  }
                : s;
        case "failed":
            return s.phase === "sending"
                ? {
                      ...s,
                      phase: "idle",
                      pending: null,
                      message: tr("That change didn't save. Try again."),
                  }
                : s;
        case "ambiguous":
            return s.phase === "sending"
                ? {
                      ...s,
                      phase: "unknown",
                      effect: "read-back",
                      message: tr(
                          "The server didn't answer, so the change may have saved.",
                      ),
                  }
                : s;
        case "read":
            if (s.phase === "reading" || s.phase === "unknown") {
                const changed = !sameList(entries, s.entries);
                let message: string | null = null;
                if (s.phase === "unknown" && changed) {
                    message = tr("That change saved.");
                } else if (s.phase === "unknown") {
                    message = tr("That change didn't save. Try again.");
                } else if (!changed) {
                    message = tr("The server didn't apply that change.");
                }
                return {
                    ...s,
                    phase: "idle",
                    entries,
                    pending: null,
                    message,
                };
            }
            return s;
        case "read-failed":
            return s.phase === "reading" || s.phase === "unknown"
                ? {
                      ...s,
                      phase: "unknown",
                      message: tr(
                          "Couldn't read the playlist back. Check it before changing it again.",
                      ),
                  }
                : s;
        case "read-only":
            return { ...s, phase: "read-only" };
        default:
            // Not shown: programmer error for an unknown reducer event.
            throw new Error(`Unknown playlist edit operation: ${event.op}`);
    }
}
