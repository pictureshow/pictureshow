/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import * as card from "./catalog-presentation";
import * as home from "./home";
import { decodePlaceholder } from "./blurhash";
import { displayServer, liveTvOffered, railIcon } from "./shell";
import { Jellyfin } from "./index";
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
    "home-notice": (i) =>
        home.homeNotice(
            i.unreachable,
            i.error,
            i.hasContent,
            i.hasDownloads,
            i.serverName,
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
            ? { badge: "unplayed", label: b }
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
    "library-rail-icon": (i) => ({ icon: railIcon(i.collectionType, i.name) }),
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
