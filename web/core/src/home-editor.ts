/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import { filterParameters, type LibraryFilters } from "../../src/library-browse";
import { nextUpRule, type NextUpRule } from "./viewer-settings";
import { homeRowSlot, type HomePrefs, type HomeRow } from "./home";
import { tr, trn } from "./words";

export type HomePinKind = "COLLECTION" | "PLAYLIST" | "FAVORITES" | "GENRE" | "STUDIO";

export type HomePin = {
    kind: HomePinKind;
    value?: string;
};

export type LibraryDisplay = {
    sortBy?: string;
    descending?: boolean;
    list?: boolean;
    /** Wide pictures instead of posters, and how large they are: chosen on other devices, kept here. */
    wide?: boolean;
    size?: string;
};

export type HomePreferences = HomePrefs & {
    pins?: HomePin[];
    landing?: string;
    libraries?: Record<string, LibraryDisplay>;
    /** SET-29: which episodes Next up offers. */
    nextUp?: NextUpRule;
};

export type HomePinQuery = {
    parentId: string;
    recursive: boolean;
    includeItemTypes: string | null;
    limit: number;
    filters: LibraryFilters;
};

export function homePinKey(pin: HomePin): string {
    return `pin:${pin.kind}:${pin.value ?? ""}`;
}

export function homePinQuery(pin: HomePin): HomePinQuery {
    const value = pin.value ?? "";
    const container = pin.kind === "COLLECTION" || pin.kind === "PLAYLIST";
    const filters: LibraryFilters = {};
    if (pin.kind === "FAVORITES") filters.favorite = true;
    if (pin.kind === "GENRE") filters.genre = value;
    if (pin.kind === "STUDIO") filters.studio = value;
    return {
        parentId: container ? value : "",
        recursive: !container,
        includeItemTypes: container ? null : "Movie,Series",
        limit: 24,
        filters,
    };
}

export function homePinQueryParameters(pin: HomePin): {
    parentId: string;
    recursive: boolean;
    filters: Record<string, string>;
} {
    const q = homePinQuery(pin);
    return {
        parentId: q.parentId,
        recursive: q.recursive,
        filters: filterParameters(q.filters),
    };
}

export function normalizeHomePreferences(p: HomePreferences = {}): Required<HomePreferences> {
    return {
        order: [...(p.order ?? [])],
        hidden: [...(p.hidden ?? [])],
        pins: (p.pins ?? []).map((pin) => ({ kind: pin.kind, value: pin.value ?? "" })),
        mergeWatching: p.mergeWatching !== false,
        hiddenSeries: [...(p.hiddenSeries ?? [])],
        landing: p.landing ?? "home",
        libraries: Object.fromEntries(
            Object.entries(p.libraries ?? {}).map(([k, v]) => [
                k,
                {
                    sortBy: v.sortBy ?? "SortName",
                    descending: v.descending ?? false,
                    list: v.list ?? false,
                    ...(v.wide ? { wide: true } : {}),
                    ...(v.size && v.size !== "Medium" ? { size: v.size } : {}),
                },
            ]),
        ),
        optionalRows: [...(p.optionalRows ?? [])],
        nextUp: nextUpRule(p.nextUp),
        putAway: { ...(p.putAway ?? {}) },
    };
}
/**
 * HOME-32: beside the layout, not in it. An app that doesn't know these shows writes the whole
 * layout back without them, and leaves a key it doesn't know alone.
 */
const PUT_AWAY = "pictureshow.putAway.v1";
function readPutAway(raw: unknown): Record<string, string> | null {
    if (typeof raw !== "string") return null;
    try {
        const shows = JSON.parse(raw);
        return shows &&
            typeof shows === "object" &&
            !Array.isArray(shows) &&
            Object.values(shows).every((v) => typeof v === "string")
            ? shows
            : null;
    } catch {
        // An unreadable list only brings shows back; it doesn't cost the viewer their layout.
        return null;
    }
}

export function homeLanding(
    ready: boolean,
    applied: boolean,
    selection: string,
    libraryIds: Iterable<string>,
): string | null {
    if (!ready || applied) return null;
    if (selection === "libraries") return selection;
    const ids = new Set(libraryIds);
    if (selection.startsWith("library:") && ids.has(selection.slice("library:".length))) {
        return selection;
    }
    return "home";
}

export function homeEditorPinLabel(pin: HomePin, rows: HomeRow[]): string {
    const key = homePinKey(pin);
    const found = rows.find((r) => r.key === key && r.items.length > 0)?.title;
    if (found) return found;
    switch (pin.kind) {
        case "COLLECTION":
            return tr("Pinned collection");
        case "PLAYLIST":
            return tr("Pinned playlist");
        case "FAVORITES":
            return tr("Pinned favorites");
        case "GENRE":
            return tr("Pinned genre");
        case "STUDIO":
            return tr("Pinned studio");
    }
}

export function homePreferencesDocument(
    before: Record<string, unknown>,
    preferences: HomePreferences,
): Record<string, unknown> {
    const existingCustom =
        before.CustomPrefs &&
        typeof before.CustomPrefs === "object" &&
        !Array.isArray(before.CustomPrefs)
            ? (before.CustomPrefs as Record<string, unknown>)
            : {};
    const { putAway, ...layout } = normalizeHomePreferences(preferences);
    return {
        ...before,
        CustomPrefs: {
            ...existingCustom,
            "pictureshow.home.v1": JSON.stringify(layout),
            ...(Object.keys(putAway).length || PUT_AWAY in existingCustom
                ? { [PUT_AWAY]: JSON.stringify(putAway) }
                : {}),
        },
        Client: "pictureshow",
    };
}

export function readHomePreferences(
    document: Record<string, unknown>,
): Required<HomePreferences> | null {
    try {
        const custom = document.CustomPrefs;
        if (!custom || typeof custom !== "object" || Array.isArray(custom)) return null;
        const raw = (custom as Record<string, unknown>)["pictureshow.home.v1"];
        if (typeof raw !== "string") return null;
        const parsed = JSON.parse(raw);
        if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) return null;
        const putAway = readPutAway(
            (custom as Record<string, unknown>)[PUT_AWAY],
        );
        return normalizeHomePreferences({
            ...(parsed as HomePreferences),
            ...(putAway ? { putAway } : {}),
        });
    } catch {
        return null;
    }
}

export function homeRowEditHint(
    shown: boolean,
    moving: boolean,
    tv: boolean,
): string | null {
    const parts: string[] = [];
    if (!shown) parts.push(tr("Hidden"));
    if (moving) {
        parts.push(
            tv
                ? tr("Moving · Up/Down · OK to drop")
                : tr("Moving · Release to drop"),
        );
    }
    return parts.length ? parts.join(" · ") : null;
}

export function editableHomeKeys(
    keys: string[],
    preferences: HomePreferences,
): string[] {
    const mergeWatching = preferences.mergeWatching !== false;
    const inactive = mergeWatching
        ? new Set(["resume", "nextup"])
        : new Set(["watching"]);
    const order = preferences.order ?? [];
    return [...new Set(keys)]
        .filter((k) => !inactive.has(k))
        .map((key, index) => ({ key, index, slot: homeRowSlot(key, order) }))
        .sort((a, b) => a.slot - b.slot || a.index - b.index)
        .map((entry) => entry.key);
}

export function moveHomeRow(
    order: string[],
    visible: string[],
    key: string,
    delta: number,
): string[] {
    const active = [...new Set(visible)];
    const from = active.indexOf(key);
    if (from < 0) return order;
    const to = Math.max(0, Math.min(active.length - 1, from + delta));
    if (from === to) return order;
    const [item] = active.splice(from, 1);
    active.splice(to, 0, item);
    const complete = [...new Set([...order, ...visible])];
    const visibleSet = new Set(visible);
    let idx = 0;
    return complete.map((k) => (visibleSet.has(k) ? active[idx++] : k));
}

export function namedPickerChoices<T extends { Id: string }>(
    current: T[],
    page: T[],
    term: string,
    offset: number,
): T[] {
    const source = !term.trim() && offset === 0 ? [...current, ...page] : page;
    const seen = new Set<string>();
    const out: T[] = [];
    for (const item of source) {
        if (seen.has(item.Id)) continue;
        seen.add(item.Id);
        out.push(item);
    }
    return out;
}

export function offerRestoreAllSeries(
    hidden: Iterable<string>,
    available: Iterable<string>,
): boolean {
    const hiddenSet = new Set(hidden);
    const availableSet = new Set(available);
    if (hiddenSet.size > 1) return true;
    for (const id of hiddenSet) {
        if (!availableSet.has(id)) return true;
    }
    return false;
}

export function nextUpSeriesHint(shown: boolean): string {
    return shown ? tr("Shown in Next up") : tr("Removed from Next up");
}

export function homePinPickerSupport(
    pinned: boolean,
    count: number | null | undefined,
): string | null {
    const parts: string[] = [];
    if (pinned) parts.push(tr("On your home"));
    if (count != null) parts.push(trn(count, "{n} title", "{n} titles"));
    return parts.length ? parts.join(" · ") : null;
}

export function resetHomeLayout(
    preferences: HomePreferences,
    confirmed: boolean,
): Required<HomePreferences> {
    const norm = normalizeHomePreferences(preferences);
    return confirmed
        ? // What was taken out of Continue watching isn't part of the layout (HOME-32).
          normalizeHomePreferences({
              libraries: norm.libraries,
              putAway: norm.putAway,
          })
        : norm;
}

export function namedPickerFocusTarget(
    hasChoices: boolean,
    hasAny: boolean,
    hasSelection: boolean,
    editing = false,
): string {
    if (editing) return "search-field";
    if (!hasChoices && !hasAny) return "search";
    if (hasAny && (!hasSelection || !hasChoices)) return "any";
    return "choice";
}

export function canOpenHomeEditor(preferencesReady: boolean): boolean {
    return preferencesReady;
}

export function hasControlSelection(selected: boolean | null | undefined): boolean {
    return selected != null;
}

export function homeSavePresentation(
    tv: boolean,
    saving: boolean,
    retryable: boolean,
    hasMessage: boolean,
): string {
    if (saving) return tv ? "progress" : "none";
    if (retryable && hasMessage) return "failure";
    return "none";
}

export function retryHomeSaveOnOpen(
    ready: boolean,
    retryable: boolean,
    saving: boolean,
): boolean {
    return ready && retryable && !saving;
}

export type HomePreferencesAccountSnapshot = {
    accounts: string[];
    homePreferences: Record<string, Required<HomePreferences>>;
    pendingHomePreferences: Set<string>;
};

export interface HomePreferencesAccountStore {
    load(): Promise<HomePreferencesAccountSnapshot>;
    saveHomePreferences(
        accountKey: string,
        preferences: Required<HomePreferences>,
        pending: boolean,
    ): Promise<void>;
    expire(accountKey: string): Promise<void>;
}

export interface HomePreferencesService {
    displayPreferences(): Promise<Record<string, unknown>>;
    saveDisplayPreferences(document: Record<string, unknown>): Promise<void>;
}

export type HomePreferencesRead = {
    preferences: Required<HomePreferences>;
    status: string | null;
    retrySave: boolean;
};

export class HomePreferencesStore {
    private queue: Promise<unknown> = Promise.resolve();

    constructor(
        private service: HomePreferencesService,
        private accounts: HomePreferencesAccountStore,
    ) {}

    private serialize<T>(fn: () => Promise<T>): Promise<T> {
        const run = this.queue.then(fn, fn);
        this.queue = run.then(
            () => undefined,
            () => undefined,
        );
        return run;
    }

    read(accountKey: string): Promise<HomePreferencesRead> {
        return this.serialize(() => this.readLocked(accountKey));
    }

    private async readLocked(accountKey: string): Promise<HomePreferencesRead> {
        const snapshot = await this.accounts.load();
        const local =
            snapshot.homePreferences[accountKey] ?? normalizeHomePreferences();
        if (snapshot.pendingHomePreferences.has(accountKey)) {
            return {
                preferences: local,
                status: tr("Couldn’t save to your server. Saved on this device."),
                retrySave: true,
            };
        }
        let remoteDoc: Record<string, unknown>;
        try {
            remoteDoc = await this.service.displayPreferences();
        } catch (err: any) {
            if (err?.kind === "EXPIRED") await this.accounts.expire(accountKey);
            return {
                preferences: local,
                status: tr("Using this device's layout. Server preferences could not be read."),
                retrySave: false,
            };
        }
        const preferences = readHomePreferences(remoteDoc) ?? local;
        if (snapshot.accounts.includes(accountKey)) {
            try {
                await this.accounts.saveHomePreferences(
                    accountKey,
                    preferences,
                    false,
                );
            } catch {
                return {
                    preferences,
                    status: tr("Using the server layout. Could not save a copy on this device."),
                    retrySave: false,
                };
            }
        }
        return { preferences, status: null, retrySave: false };
    }

    change(
        accountKey: string,
        transform: (current: Required<HomePreferences>) => HomePreferences,
    ): Promise<HomePreferencesRead> {
        return this.serialize(async () => {
            const current = (await this.readLocked(accountKey)).preferences;
            const next = normalizeHomePreferences(transform(current));
            try {
                await this.accounts.saveHomePreferences(accountKey, next, true);
            } catch {
                return {
                    preferences: current,
                    status: tr("Could not save the layout on this device. Try again."),
                    retrySave: false,
                };
            }
            let document: Record<string, unknown>;
            try {
                document = await this.service.displayPreferences();
            } catch (err: any) {
                if (err?.kind === "EXPIRED") await this.accounts.expire(accountKey);
                return {
                    preferences: next,
                    status: tr("Couldn’t save to your server. Saved on this device."),
                    retrySave: true,
                };
            }
            try {
                await this.service.saveDisplayPreferences(
                    homePreferencesDocument(document, next),
                );
            } catch (err: any) {
                if (err?.kind === "EXPIRED") await this.accounts.expire(accountKey);
                return {
                    preferences: next,
                    status: tr("Couldn’t save to your server. Saved on this device."),
                    retrySave: true,
                };
            }
            try {
                await this.accounts.saveHomePreferences(accountKey, next, false);
            } catch {
                return {
                    preferences: next,
                    status: tr("Saved on the server and this device. Couldn’t confirm the save on this device."),
                    retrySave: true,
                };
            }
            return { preferences: next, status: null, retrySave: false };
        });
    }
}
