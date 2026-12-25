/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import * as card from "./catalog-presentation";
import * as home from "./home";
import * as homeEditor from "./home-editor";
import { decodePlaceholder } from "./blurhash";
import {
    displayServer,
    liveTvOffered,
    quickConnectApprovalUrl,
    railIcon,
} from "./shell";
import { Jellyfin } from "./index";
import { ParityCatalogClient } from "./parity";
import {
    applyConfig,
    rowDestination,
    viewerLibraries,
} from "../../src/home-data";

const toHex = (c: number) =>
    "#" + c.toString(16).toUpperCase().padStart(6, "0");
const ids = (rows: home.HomeRow[]) =>
    rows.map((r) => ({ key: r.key, ids: r.items.map((i) => i.Id) }));
function abbreviatedRows(
    rows: {
        key: string;
        title: string;
        items: { id: string; seriesId?: string }[];
    }[],
): home.HomeRow[] {
    return rows.map((r) => ({
        ...r,
        items: r.items.map((i) => ({
            Id: i.id,
            Name: "",
            Type: "",
            SeriesId: i.seriesId,
        })),
    }));
}
export const homeVectorOperations: Record<string, (i: any) => unknown> = {
    "watched-since": (i) => home.watchedSince(i.before, i.now),
    "home-notice": (i) =>
        home.homeNotice(
            i.unreachable,
            i.error,
            i.hasContent,
            i.hasDownloads,
            i.serverName,
            i.reach,
            i.device,
        ),
    "catalog-views-display-hidden": (i) => catalogCall(i.kind),
    "catalog-latest-authority": (i) => catalogCall(i.kind),
    "hero-art": (i) => card.heroArt(i.item),
    "hero-facts": (i) => card.heroFacts(i.item, i.nowEpochMillis),
    "hero-summary": (i) => card.heroSummary(i.item),
    "home-hero-summary": (i) => card.homeSummary(i.item),
    "home-hero-shows-facts": (i) =>
        card.showHeroFacts(i.item, i.nowEpochMillis),
    blurhash: (i) => {
        const decoded = decodePlaceholder(i.hash, i.width, i.height);
        return {
            components: decoded.components,
            averageColor:
                decoded.averageColor === null
                    ? null
                    : toHex(decoded.averageColor),
            pixels: decoded.pixels?.map(toHex) ?? null,
        };
    },
    "card-badge": (i) => {
        const b = card.cardBadge(i.item);
        return b && b !== "watched"
            ? {
                  badge: i.item.Type === "BoxSet" ? "titles" : "unplayed",
                  label: b,
              }
            : { badge: b };
    },
    "card-progress": (i) => ({
        progress: card.cardProgress(i.item, i.override),
    }),
    "card-caption": (i) => ({ caption: card.cardCaption(i.item) }),
    "episode-code": (i) => ({ code: card.episodeCode(i.item) }),
    "resume-trickplay": (i) => {
        const frame = card.resumeFrame(i.item, i.preferredWidth);
        if (!frame) return { target: null };
        const { info, ...target } = frame;
        return target;
    },
    "home-rows": (i) =>
        ids(home.homeRows(abbreviatedRows(i.rows), i.preferences)),
    "home-rows-so-far": (i) =>
        ids(
            home.homeRows(
                abbreviatedRows(i.rows),
                i.preferences,
                {},
                i.pending,
            ),
        ),
    "home-rows-captioned": (i) =>
        home.homeRows(i.rows, i.preferences, i.watchingEvidence).map((r) => ({
            key: r.key,
            title: r.title,
            ids: r.items.map((v) => v.Id),
            captions: r.captions ?? {},
        })),
    "home-card-caption": (i) => home.homeCardCaption(i.row, i.item, i.caption),
    "watching-removal": (i) => home.watchingRemoval(i.item, i.showLastWatched),
    "home-card-subtitle": (i) =>
        home.homeSubtitle(i.item, i.caption, i.library),
    "home-duplicate-ids": (i) => {
        const d = home.duplicateIds(i.rows);
        return [
            ...new Set<string>(
                i.rows.flatMap((r: home.HomeRow) => r.items.map((v) => v.Id)),
            ),
        ].filter((id) => d.has(id));
    },
    "home-row-destination": (i) => rowDestination(i.key),
    "home-user-configuration": (i) =>
        ids(
            applyConfig(i.libraries, i.latest, i.configuration).filter(
                (r) => r.items.length,
            ),
        ),
    "home-row-visible": (i) => home.rowVisible(i.key, i.preferences),
    "server-display-name": (i) => displayServer(i.server, i.all),
    "live-tv-offered": (i) => liveTvOffered(i.info, i.userId),
    "quick-connect-approval-url": (i) =>
        quickConnectApprovalUrl(i.serverUrl, i.code),
    "library-rail-icon": (i) => ({ icon: railIcon(i.collectionType, i.name) }),
    "home-retry-on-open": (i) =>
        homeEditor.retryHomeSaveOnOpen(i.ready, i.retryable, i.saving),
    "home-save-presentation": (i) =>
        homeEditor.homeSavePresentation(
            i.tv,
            i.saving,
            i.retryable,
            i.hasMessage,
        ),
    "named-picker-focus-target": (i) =>
        homeEditor.namedPickerFocusTarget(
            i.hasChoices,
            i.hasAny,
            i.hasSelection,
            i.editing ?? false,
        ),
    "reset-home-layout": (i) =>
        homeEditor.resetHomeLayout(i.preferences, i.confirmed),
    "restore-all-series": (i) =>
        homeEditor.offerRestoreAllSeries(i.hidden, i.available),
    "next-up-series-hint": (i) => homeEditor.nextUpSeriesHint(i.shown),
    "home-pin-picker-support": (i) =>
        homeEditor.homePinPickerSupport(i.pinned, i.count),
    "editor-row-hint": (i) =>
        homeEditor.homeRowEditHint(i.shown, i.moving, i.tv),
    "named-picker-choices": (i) =>
        homeEditor
            .namedPickerChoices(
                i.current.map((x: { id: string }) => ({ Id: x.id })),
                i.page.map((x: { id: string }) => ({ Id: x.id })),
                i.term,
                i.offset,
            )
            .map((x) => x.Id),
    "home-editor-pin-label": (i) =>
        homeEditor.homeEditorPinLabel(i.pin, abbreviatedRows(i.rows)),
    "home-landing": (i) =>
        homeEditor.homeLanding(
            i.ready,
            i.applied,
            i.selection,
            i.libraryIds,
        ),
    "home-pin-query": (i) => homeEditor.homePinQueryParameters(i),
    "home-preferences-document": (i) => {
        const before = i.document;
        const prefs = homeEditor.normalizeHomePreferences(i.preferences);
        const after = homeEditor.homePreferencesDocument(before, prefs);
        const beforeCustom = before.CustomPrefs ?? {};
        const afterCustom = (after.CustomPrefs ?? {}) as Record<string, unknown>;
        const preserved =
            Object.entries(before)
                .filter(([k]) => k !== "CustomPrefs")
                .every(([k, v]) => JSON.stringify(after[k]) === JSON.stringify(v)) &&
            Object.entries(beforeCustom).every(
                ([k, v]) => JSON.stringify(afterCustom[k]) === JSON.stringify(v),
            );
        const roundtrip =
            JSON.stringify(homeEditor.readHomePreferences(after)) ===
            JSON.stringify(prefs);
        return { preserved, roundtrip };
    },
    "home-preferences-local-failure": async (i) => {
        const afterPost = Boolean(i.afterPost);
        let post = false;
        let reject = false;
        const accountKey = "s:v";
        const storedPrefs: Record<string, Required<homeEditor.HomePreferences>> = {};
        const pending = new Set<string>();
        const accounts: homeEditor.HomePreferencesAccountStore = {
            async load() {
                return {
                    accounts: [accountKey],
                    homePreferences: { ...storedPrefs },
                    pendingHomePreferences: new Set(pending),
                };
            },
            async saveHomePreferences(key, prefs, isPending) {
                if (reject && (!afterPost || post)) {
                    throw new Error("Simulated unavailable device storage");
                }
                storedPrefs[key] = prefs;
                if (isPending) pending.add(key);
                else pending.delete(key);
            },
            async expire() {},
        };
        const remote = homeEditor.homePreferencesDocument(
            {},
            { mergeWatching: false },
        );
        const client = new ParityCatalogClient(
            {
                server: { url: "https://media.example.test" },
                account: { userId: "v", token: "fake" },
                identity: {
                    deviceId: "vector-device",
                    deviceName: "Vectors",
                    version: "1.0.0",
                },
            },
            async (_url, init) => {
                if (init?.method === "POST") {
                    post = true;
                    return new Response(null, { status: 204 });
                }
                return new Response(JSON.stringify(remote), { status: 200 });
            },
        );
        const store = new homeEditor.HomePreferencesStore(client, accounts);
        reject = true;
        const result = afterPost
            ? await store.change(accountKey, (p) => ({
                  ...p,
                  landing: "libraries",
              }))
            : await store.read(accountKey);
        return {
            merged: result.preferences.mergeWatching,
            landing: result.preferences.landing,
            warned: result.status !== null,
            serverSaved: post,
            pending: pending.has(accountKey),
        };
    },
    "catalog-parent-guard": async (i) => {
        const paths: string[] = [];
        const allowed = Boolean(i.allowed);
        const client = new ParityCatalogClient(
            {
                server: { url: "https://media.example.test" },
                account: { userId: "v", token: "fake" },
                identity: {
                    deviceId: "vector-device",
                    deviceName: "Vectors",
                    version: "1.0.0",
                },
            },
            async (url) => {
                const path = new URL(String(url)).pathname;
                paths.push(path);
                if (path === "/Items/library" && !allowed) {
                    return new Response("{}", { status: 404 });
                }
                if (path === "/Items/library") {
                    return new Response(
                        JSON.stringify({ Id: "library", Type: "CollectionFolder" }),
                        { status: 200 },
                    );
                }
                if (path === "/Items") {
                    return new Response("{}", { status: 401 });
                }
                if (path === "/Items/Filters") {
                    return new Response(
                        JSON.stringify({ Genres: ["Visible genre"] }),
                        { status: 200 },
                    );
                }
                return new Response(
                    JSON.stringify({
                        Items: [{ Id: "choice", Name: "Visible choice" }],
                    }),
                    { status: 200 },
                );
            },
        );
        let failed = false;
        try {
            if (i.kind === "facets") await client.facets("library");
            else await client.namedItems(i.kind, "library");
        } catch {
            failed = true;
        }
        return { paths, failed };
    },
    "editor-visible-rows": (i) =>
        homeEditor.editableHomeKeys(i.keys, i.preferences),
    "editor-move-row": (i) =>
        homeEditor.moveHomeRow(i.order, i.visible, i.key, i.delta),
    "editor-move-sequence": (i) => {
        let prefs: homeEditor.HomePreferences = {
            order: i.order,
            mergeWatching: false,
        };
        for (const delta of i.deltas as number[]) {
            prefs = {
                ...prefs,
                order: homeEditor.moveHomeRow(
                    prefs.order ?? [],
                    homeEditor.editableHomeKeys(i.visible, prefs),
                    i.key,
                    delta,
                ),
            };
        }
        return prefs.order;
    },
    "control-selection": (i) => homeEditor.hasControlSelection(i.selected),
    "home-editor-entry": (i) =>
        homeEditor.canOpenHomeEditor(i.preferencesReady),
};

async function catalogCall(kind: string) {
    const paths: string[] = [];
    let includeHidden: string | null = null;
    const server = {
        id: "server",
        name: "Library",
        url: "https://example.test",
        version: "12",
    };
    const client = new Jellyfin(
        server,
        "browser",
        {
            server,
            user: { Id: "viewer", Name: "Viewer" },
            deviceId: "browser",
            accessToken: "fixture",
        },
        async (input) => {
            const url = new URL(input.toString());
            paths.push(url.pathname);
            includeHidden = url.searchParams.get("includeHidden");
            return new Response(JSON.stringify({ Items: [] }), {
                status: url.pathname === "/Items" ? 401 : 200,
            });
        },
    );
    let failed = false;
    try {
        if (kind === "latest") await client.latest("library");
        else await viewerLibraries(client);
    } catch {
        failed = true;
    }
    return { paths, failed, ...(kind === "views" ? { includeHidden } : {}) };
}
