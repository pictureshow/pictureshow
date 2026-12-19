import {
    libraryArt,
    libraryArtQuery,
    playlistArt,
} from "../../src/playlist-art";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import * as search from "./catalog-search";
import * as family from "./detail-family";
import * as discovery from "./discovery";
import { decodeCatalog, serverText } from "./server-text";
import * as facts from "../../src/detail-facts";
import * as browse from "../../src/library-browse";
import { libraryTabs, suggestionItems } from "../../src/catalog-sections";
import type { Item } from "./index";
const ids = (items: Item[]) => items.map((i) => i.Id);
export const browseSliceVectors: Record<
    string,
    Record<string, (i: any) => unknown>
> = {
    "search-presentation": {
        "search-correction": (i) => search.correctedSearch(i.query, i.titles),
        "search-group-order": (i) => search.searchGroupOrder(i.query, i.groups),
        "search-duplicate-ids": (i) => search.searchDuplicateIds(i.items),
        "search-library-name": (i) =>
            search.searchLibraryName(i.ancestors, i.libraries),
        "voice-search-query": (i) => search.voiceQuery(i.results),
    },
    "detail-actions": { "detail-action-slots": (i) => family.actionSlots(i) },
    "detail-family": {
        "air-date": (i) => family.airDate(i.item),
        "episode-marker": (i) => family.episodeMarker(i.item),
        "episode-title": (i) => family.episodeTitle(i.item),
        "series-years": (i) => family.seriesYears(i.item),
        "series-network": (i) => family.seriesNetwork(i.item),
        "person-facts": (i) => family.personFacts(i.item, i.today),
        "server-text": (i) => serverText(i.text),
        "server-text-item": (i) => {
            const item = decodeCatalog(i.item);
            return {
                name: item.Name,
                overview: item.Overview,
                taglines: item.Taglines,
                people: item.People.map((p: any) => p.Name + " / " + p.Role),
            };
        },
        "chapter-art-source": (i) => family.chapterArt(i.item, i.chapterIndex),
        "chapter-fallback-backdrop": (i) => family.chapterBackdrop(i.item),
        "chapter-row-times-only": (i) => family.chapterTimesOnly(i.item),
        "person-credit": (i) => family.credit(i.person),
        "detail-play-label": (i) => family.playLabel(i.item, i.playItem),
        "detail-primary-label": (i) => family.primaryLabel(i.item, i.playItem),
        "chapter-cards": (i) =>
            family
                .chapterCards(i.chapters)
                .map(({ index, name, start }) => ({ index, name, start })),
        "trailer-thumbnail": (i) => discovery.trailerThumbnail(i.url),
        "filmography-rows": (i) =>
            family.filmography(i.items).map((r) => {
                const art = Object.fromEntries(
                    r.items
                        .filter((it) => it.ImageTags?.Primary)
                        .map((it) => [it.Id, it.ImageTags!.Primary]),
                );
                return {
                    title: r.title,
                    ids: ids(r.items),
                    ...(r.captions && Object.keys(r.captions).length
                        ? { captions: r.captions }
                        : {}),
                    ...(Object.keys(art).length ? { art } : {}),
                };
            }),
    },
    "detail-facts": {
        "detail-media-facts": (i) =>
            facts.mediaFacts(i.source, i.preferredLanguage, i.captionLanguage),
        "detail-credits": (i) => facts.creditsChoices(i.people)[0] ?? null,
        "detail-credits-choices": (i) => facts.creditsChoices(i.people),
        "detail-tagline": (i) => facts.tagline({ Taglines: i.taglines }),
        "resume-progress": (i) => {
            const p = family.resumeProgress(i.item);
            return p
                ? { ...p, fraction: Math.round(p.fraction * 1000) / 1000 }
                : null;
        },
    },
    discovery: {
        "detail-reads": (i) => discovery.discoveryReads(i.type),
        "extra-label": (i) => discovery.extraLabel(i.extraType),
        extras: (i) => ids(discovery.extras(i.items)),
        "more-like-this": (i) =>
            ids(discovery.similarItems(i.self, i.similar, i.limit)),
        "photo-step": (i) =>
            discovery.photoStep(i.index, i.count, i.forward, i.slideshow),
        "photo-url": (i) => {
            const p = discovery.photoPath(i.item, i.maxWidth, i.maxHeight);
            return p ? i.server.replace(/\/+$/, "") + "/" + p : null;
        },
        trailers: (i) => discovery.trailerChoices(i.local, i.remote),
        "youtube-id": (i) => discovery.youTubeId(i.url),
    },
    "personal-discovery": {
        "search-suggestions": (i) =>
            ids(
                suggestionItems(
                    i.suggestions ?? [],
                    i.popularUnwatched ?? [],
                    i.nextUp ?? [],
                    i.limit,
                ),
            ),
    },
    "browse-cards": {
        "playlist-collage": (i) => ({
            needsCollage: i.item.Type === "Playlist",
            tiles: playlistArt(i.children).map((t) =>
                [t.itemId, t.kind, t.tag].join("/"),
            ),
        }),
        "library-art": (i) => ({
            types: libraryArtQuery(i.item)?.types ?? null,
            sortBy: libraryArtQuery(i.item)?.sortBy ?? null,
            tiles: libraryArt(i.titles).map((t) =>
                [t.itemId, t.kind, t.tag].join("/"),
            ),
        }),
        "library-tabs": (i) => ({
            tabs: libraryTabs(i.collectionType, i.collections, i.genres),
        }),
        "letter-rail-shown": (i) => ({
            shown: browse.showLetterRail(i.sortBy, i.available, i.total),
        }),
    },
    "grid-navigation": {
        "grid-vertical-outcome": (i) =>
            browse.gridMove(
                i.index,
                i.columns,
                i.count,
                i.down,
                i.loadingMore,
                i.pageFailed,
            ),
        "grid-hold-release": (i) =>
            browse.gridMove(
                i.index,
                i.columns,
                i.count,
                true,
                false,
                i.pageFailed,
            ),
        "grid-sort-fields": () => Object.keys(browse.sortLabels),
        "sort-has-direction": (i) => browse.sortHasDirection(i.sortBy),
        "grid-position-label": (i) =>
            browse.gridPosition(i.focusedIndex, i.total),
        "grid-strip-detail": (i) =>
            browse.gridSortLabel(i.sortBy, i.descending),
    },
};
