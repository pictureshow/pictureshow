import {
    libraryArt,
    libraryArtQuery,
    playlistArt,
} from "../../src/playlist-art";
/* SPDX-License-Identifier: MPL-2.0 — Copyright (c) Legitimate LLC */
import * as search from "./catalog-search";
import * as card from "./catalog-presentation";
import * as family from "./detail-family";
import * as discovery from "./discovery";
import * as gridNav from "./grid-navigation";
import * as home from "./home";
import * as musicCatalog from "./music-catalog";
import * as personal from "./personal-discovery";
import * as lists from "./title-lists";
import { SeekPreviewPolicy } from "./seek-previews";
import { decodeCatalog, serverText } from "./server-text";
import * as facts from "../../src/detail-facts";
import * as browse from "../../src/library-browse";
import { libraryTabs } from "../../src/catalog-sections";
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
    "title-lists": {
        "show-page-episode": (i) =>
            lists.showPageEpisode(
                i.title,
                i.season,
                i.episodes,
                i.shown,
                i.nextUp,
            )?.Id ?? null,
        "season-page-episode": (i) =>
            lists.seasonPageEpisode(i.season, i.episodes, i.shown, i.nextUp)
                ?.Id ?? null,
        "series-next-up": (i) => ids(lists.seriesNextUp(i.nextUp, i.playing)),
        "next-up-beside-resume": (i) =>
            ids(home.nextUpBesideResume(i.resume, i.nextUp)),
        "collection-rows": (i) =>
            lists
                .collectionRows(i.items)
                .map((r) => ({ title: r.title, ids: ids(r.items) })),
        "list-queue": (i) => ids(lists.listQueue(i.items, i.from)),
        "list-read": async (i) => {
            const pages = structuredClone(i.pages),
                asked: number[] = [],
                reader = new lists.ListReader<any>(i.titles, async (t, at) => {
                    asked.push(at);
                    return pages[t.Id].shift();
                });
            let read = await reader.read(300);
            for (let n = i.again ?? 0; n > 0; n--)
                read = await reader.read(300);
            return {
                ids: ids(read),
                failed: reader.failed,
                ...(i.again !== undefined && { asked }),
            };
        },
        "list-place": (i) => lists.listPlace(i.queue, i.at, i.playing),
        "list-count": (i) => lists.listCountLabel(i.items, i.total),
        "list-length": (i) => lists.listLengthLabel(i.ticks),
    },
    "detail-actions": { "detail-action-slots": (i) => family.actionSlots(i) },
    "detail-family": {
        "air-date": (i) => family.airDate(i.item),
        "episode-marker": (i) => family.episodeMarker(i.item),
        "episode-title": (i) => family.episodeTitle(i.item),
        "numbered-episode-title": (i) => family.numberedEpisodeTitle(i.item),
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
        "player-strip": (i) =>
            family.playerStrip(i.item, i.chapters, i.alone, i.inList),
        "chapter-art-source": (i) => family.chapterArt(i.item, i.chapterIndex),
        "chapter-fallback-backdrop": (i) => family.chapterBackdrop(i.item),
        "chapter-row-times-only": (i) => family.chapterTimesOnly(i.item),
        "person-credit": (i) => family.credit(i.person),
        "season-title": (i) => family.seasonTitle(i.item),
        "detail-play-label": (i) => family.playLabel(i.item, i.playItem),
        "detail-primary-label": (i) => family.primaryLabel(i.item, i.playItem),
        "card-caption": (i) => card.cardCaption(i.item),
        "catalog-announcement": (i) => family.catalogAnnouncement(i.item),
        "home-card-subtitle": (i) => home.homeSubtitle(i.item),
        "next-caption": (i) => home.nextCaption(i.item),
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
        "still-watching": (i) =>
            discovery.stillWatchingDue(
                i.policy,
                i.episodesInARow,
                i.minutesSinceInput,
            ),
        "screensaver-art": (i) =>
            ids(
                discovery.screensaverArt(
                    i.items,
                    i.maxAge ?? null,
                    (r) => i.ratings[r] ?? null,
                ),
            ),
    },
    "personal-discovery": {
        "home-row-visible": (i) =>
            personal.isHomeRowVisible(i.key, i.preferences),
        "toggle-home-row": (i) => {
            const updated = personal.toggleHomeRowVisibility(
                i.preferences,
                i.key,
            );
            return {
                visible: personal.isHomeRowVisible(i.key, updated),
                optionalRows: [...(updated.optionalRows ?? [])].sort(),
                hidden: [...(updated.hidden ?? [])].sort(),
            };
        },
        "movie-recommendation-title": (i) =>
            personal.movieRecommendationTitle(i.type, i.baseline),
        "movie-recommendation-rows": (i) =>
            personal
                .movieRecommendationRows(
                    i.recommendations,
                    "rec:because",
                    i.maxRows ?? 2,
                    i.maxItems ?? 12,
                )
                .map((r) => ({
                    key: r.key,
                    title: r.title,
                    ids: ids(r.items),
                })),
        "top-genres": (i) =>
            personal.topGenresFromHistory(i.history, i.limit ?? 2),
        "unwatched-genre-picks": (i) =>
            ids(personal.unwatchedGenrePicks(i.items, i.excludeIds ?? [])),
        "continue-series-ids": (i) =>
            personal.continueSeriesIds(
                i.nextUp,
                i.playedEpisodes,
                i.resume,
                i.hiddenSeries ?? [],
            ),
        "continue-series-items": (i) =>
            ids(
                personal.continueSeriesItems(
                    i.series,
                    i.activeResumeSeriesIds ?? [],
                ),
            ),
        "top-cast": (i) => {
            const { people, captions, heroTitles } =
                personal.topCastFromHistory(
                    i.history,
                    i.limit ?? 16,
                    i.perTitle ?? 2,
                );
            return people.map((p) => ({
                id: p.Id,
                name: p.Name,
                caption: captions[p.Id] ?? "",
                hasImage: Boolean(p.ImageTags?.Primary?.trim()),
                heroId: heroTitles[p.Id]?.Id ?? "",
            }));
        },
        "search-suggestions": (i) =>
            ids(
                personal.searchSuggestionItems(
                    i.suggestions ?? [],
                    i.popularUnwatched ?? [],
                    i.nextUp ?? [],
                    i.limit ?? 16,
                ),
            ),
        "music-most-played-albums": (i) =>
            personal.musicMostPlayedAlbumIds(i.tracks),
        "music-most-played-artists": (i) =>
            personal.musicMostPlayedArtistIds(i.tracks),
        "music-instant-mix-seed": (i) =>
            personal.musicInstantMixSeed(i.played, i.favorites, i.recentAlbums)
                ?.Id ?? null,
    },
    "seek-previews": {
        "library-kind": (i) =>
            SeekPreviewPolicy.isVideoLibrary(i.collectionType),
        mode: (i) => SeekPreviewPolicy.mode(i.options, i.libraries),
        "options-for": (i) =>
            SeekPreviewPolicy.optionsFor(i.target, i.options, i.currentMode),
        eligible: (i) => SeekPreviewPolicy.eligible(i.item, i.intervalMs),
        progress: (i) => SeekPreviewPolicy.progress(i.items, i.options, i.mode),
        percent: (i) => SeekPreviewPolicy.percent(i.done, i.total),
        "days-left": (i) =>
            SeekPreviewPolicy.daysLeft(i.earlier ?? null, i.now, i.remaining),
        "kept-snapshot": (i) =>
            SeekPreviewPolicy.keptSnapshot(
                i.stored ?? null,
                i.storedMode ?? null,
                i.mode,
                i.now,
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
        "library-tab-count": (i) => ({
            count: card.libraryTabCount(i.heldAny, i.total, i.settled),
        }),
        "music-landing-request": (i) => {
            const req =
                i.shelf === "recently-added"
                    ? musicCatalog.musicRecentlyAddedRequest(i.library)
                    : i.shelf === "recently-played"
                      ? musicCatalog.musicRecentlyPlayedRequest(i.library)
                      : musicCatalog.musicRecentlyReleasedRequest(i.library);
            return {
                path: req.path,
                sortBy: req.parameters.sortBy,
                sortOrder: req.parameters.sortOrder,
                includeItemTypes: req.parameters.includeItemTypes,
            };
        },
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
        "fixed-head-collapses": (i) =>
            gridNav.fixedHeadCollapses(
                i.fontScale,
                i.contentFocused,
                i.assistiveServiceInUse,
            ),
        "fixed-head-in-list": (i) =>
            gridNav.fixedHeadInList(i.fontScale, i.assistiveServiceInUse),
    },
};
