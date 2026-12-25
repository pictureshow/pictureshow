/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { counted, tr, trn } from "./words";

export type SyncQuality = "UNKNOWN" | "IN_SYNC" | "CATCHING_UP" | "OUT_OF_SYNC";

export function syncQuality(
    usableClock: boolean,
    ready: boolean,
    applied: boolean,
    errorTicks: bigint | number | null | undefined,
    uncertaintyTicks: bigint | number | null | undefined,
): SyncQuality {
    if (
        !usableClock ||
        !ready ||
        !applied ||
        errorTicks == null ||
        uncertaintyTicks == null
    ) {
        return "UNKNOWN";
    }
    const err = BigInt(errorTicks);
    const unc = BigInt(uncertaintyTicks);
    if (unc < 0n || unc > 500_000n) return "UNKNOWN";
    if (err >= -1_000_000n && err <= 1_000_000n) return "IN_SYNC";
    if (err >= -10_000_000n && err <= 10_000_000n) return "CATCHING_UP";
    return "OUT_OF_SYNC";
}

export type SyncTitleScope = {
    account: string;
    membership: bigint;
    revision: bigint;
};

export function syncAcceptTitle(
    request: SyncTitleScope,
    current: SyncTitleScope,
    entryIds: Iterable<string>,
    requestedEntries: Iterable<string>,
): boolean {
    if (
        request.account !== current.account ||
        request.membership !== current.membership ||
        request.revision !== current.revision
    ) {
        return false;
    }
    const requested = [...new Set(requestedEntries)];
    if (requested.length === 0) return false;
    const present = new Set(entryIds);
    return requested.every((id) => present.has(id));
}

export type SyncPhase =
    | "EMPTY"
    | "JOINING"
    | "WAITING"
    | "WAITING_BUFFER"
    | "WAITING_SEEK"
    | "PLAYING"
    | "PAUSED"
    | "RECONNECTING"
    | "LEAVING"
    | "ERROR";

export function syncPhase(
    phase: string,
    reason?: string | null,
): SyncPhase {
    switch (phase.toLowerCase()) {
        case "joining":
            return "JOINING";
        case "waiting":
            if (reason === "Buffer") return "WAITING_BUFFER";
            if (reason === "Seek") return "WAITING_SEEK";
            return "WAITING";
        case "playing":
            return "PLAYING";
        case "paused":
            return "PAUSED";
        case "reconnecting":
            return "RECONNECTING";
        case "leaving":
            return "LEAVING";
        case "error":
            return "ERROR";
        default:
            return "EMPTY";
    }
}

export type SyncPeople = {
    names: string[];
    remaining: number;
};

export function syncPeople(names: string[]): SyncPeople {
    return {
        names: names.slice(0, 4),
        remaining: Math.max(0, names.length - 4),
    };
}

export function syncTransportAvailable(
    usable: boolean,
    queueEntries: number,
): boolean {
    return usable && queueEntries > 0;
}

export type SyncNavigationAuthority = {
    repeatMode: string | null;
    entryIds: string[];
    currentEntryId: string | null;
};

export function syncDirectionAvailable(
    usable: boolean,
    queueEntries: number,
    previous: boolean,
    navigation: SyncNavigationAuthority | null | undefined,
): boolean {
    const general = syncTransportAvailable(usable, queueEntries);
    if (!general || navigation?.repeatMode !== "RepeatNone") return general;
    const entries = navigation.entryIds;
    if (
        entries.length !== queueEntries ||
        entries.some((e) => !e.trim()) ||
        new Set(entries).size !== entries.length
    ) {
        return general;
    }
    const current = navigation.currentEntryId;
    if (current == null) return general;
    const index = entries.indexOf(current);
    if (index < 0) return general;
    return previous ? index > 0 : index < entries.length - 1;
}

export function syncPanelQuality(
    quality: SyncQuality,
    recoveryOffered: boolean,
): SyncQuality {
    return recoveryOffered ? "UNKNOWN" : quality;
}

export function syncChipShowsQuality(quality: SyncQuality): boolean {
    return quality !== "UNKNOWN";
}

export function syncShowsLocalPlayback(queueEntries: number): boolean {
    return queueEntries > 0;
}

export function syncChipName(
    name: string,
    graphemeEnds: number[],
    fits: (candidate: string) => boolean,
): string | null {
    if (fits(name)) return name;
    if (graphemeEnds.length < 6) return null;
    for (let i = graphemeEnds.length - 1; i >= 5; i--) {
        const end = graphemeEnds[i];
        if (end === name.length) continue;
        const candidate = name.slice(0, end) + "…";
        if (fits(candidate)) return candidate;
    }
    return null;
}

export function syncPlayerPrimaryAction(
    participating: boolean,
    usable: boolean,
    queueEntries: number,
    phase: string,
    localShowPlayButton: boolean,
): string | null {
    if (!participating) return localShowPlayButton ? "play" : "pause";
    if (!usable || queueEntries <= 0) return null;
    return phase === "Playing" ? "pause" : "play";
}

export function syncPlayerSpeedSelection(participating: boolean): {
    selectionAllowed: boolean;
    explanationRequired: boolean;
} {
    return {
        selectionAllowed: !participating,
        explanationRequired: participating,
    };
}

export function syncWatchingCount(count: number): string {
    return trn(count, "{n} person watching", "{n} people watching", {
        n: counted(count),
    });
}

export type RemotePickerPresentation = {
    dialogTitle: string;
    titleIsHeading: boolean;
    thisDeviceOption: boolean;
};

export function remotePickerPresentation(
    mediaRequestPresent: boolean,
): RemotePickerPresentation {
    return {
        dialogTitle: mediaRequestPresent
            ? // For translators: heads a list of devices to play on.
              tr("Play on")
            : tr("Choose a TV"),
        titleIsHeading: true,
        thisDeviceOption: mediaRequestPresent,
    };
}
