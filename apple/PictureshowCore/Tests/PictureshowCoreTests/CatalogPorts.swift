// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
@testable import PictureshowCore

enum CatalogPorts {
    typealias Row = [String: Any]

    static func run(_ suite: String, _ op: String, _ vector: Row, _ document: Row) throws -> Any {
        guard let input = vector["input"] as? Row else { throw failure(op) }
        switch suite {
        case "detail-family", "detail-facts", "detail-actions": return try detail(op, input)
        case "music-browse", "music-lyrics", "music-photo": return try music(op, input)
        case "music-catalog":
            return try MusicVectorRunner.execute(suite: suite, operation: op, input: input, context: document["context"] as? Row ?? [:])
        case "browse-cards" where op == "music-landing-request": return try music(op, input)
        case "browse-cards", "grid-navigation", "search-presentation": return try browse(op, input)
        case "personal-discovery": return try personal(op, input)
        case "title-lists": return try lists(op, input)
        default: throw failure(op)
        }
    }

    static func failure(_ op: String) -> NSError { NSError(domain: "Invalid catalog vector \(op)", code: 1) }

    static func decode<T: Decodable>(_ type: T.Type, _ value: Any?) throws -> T {
        guard let value else { throw failure("missing input") }
        return try JSONDecoder().decode(type, from: JSONSerialization.data(withJSONObject: value))
    }

    static func nullable<T>(_ value: T?) -> Any { value as Any? ?? NSNull() }

    static func lists(_ op: String, _ i: Row) throws -> Any {
        func items(_ key: String) throws -> [MediaItem] { try decode([MediaItem].self, i[key] ?? []) }
        switch op {
        case "season-page-episode":
            return try nullable(Catalog.seasonPageEpisode(season: decode(MediaItem.self, i["season"]), episodes: items("episodes"),
                                                          shownID: i["shown"] as? String, nextUp: items("nextUp"))?.id)
        case "show-page-episode":
            let season = try (i["season"] as? Row).map { try decode(MediaItem.self, $0) }
            return try nullable(Catalog.showPageEpisode(title: decode(MediaItem.self, i["title"]), season: season,
                                                        episodes: items("episodes"), shownID: i["shown"] as? String, nextUp: items("nextUp"))?.id)
        case "series-next-up": return try Catalog.seriesNextUp(items("nextUp"), playing: i["playing"] as? String).map(\.id)
        case "next-up-beside-resume": return try Catalog.nextUpBesideResume(resume: items("resume"), next: items("nextUp")).map(\.id)
        case "collection-rows": return try Catalog.collectionRows(items("items")).map { ["title": $0.title, "ids": $0.items.map(\.id)] as Row }
        case "list-queue": return try Catalog.listQueue(items("items"), from: i["from"] as! Int).map(\.id)
        case "list-read":
            var pages = (i["pages"] as! Row).mapValues { $0 as! [Any] }
            var reader = ListReader(try items("titles")), asked: [Int] = []
            let again = i["again"] as? Int
            for _ in 0...(again ?? 0) {
                reader.again()
                while let (title, offset) = reader.wanted(300) {
                    asked.append(offset)
                    let page = pages[title.id]!.removeFirst() as? Row
                    reader.take(try page.map { try decode(ItemPage.self, ["Items": $0["items"]!, "TotalRecordCount": $0["total"]!]) })
                }
            }
            var answer: Row = ["ids": reader.out.map(\.id), "failed": reader.failed]
            if again != nil { answer["asked"] = asked }
            return answer
        case "list-place": return Catalog.listPlace(queue: i["queue"] as! [String], at: i["at"] as! Int, playing: i["playing"] as! String)
        case "list-count": return try Catalog.listCountLabel(items("items"), total: i["total"] as! Int)
        case "list-length": return Catalog.listLengthLabel((i["ticks"] as! NSNumber).int64Value)
        default: throw failure(op)
        }
    }

    static func personal(_ op: String, _ i: Row) throws -> Any {
        func items(_ key: String) throws -> [MediaItem] { try decode([MediaItem].self, i[key]) }
        func music(_ key: String) throws -> [MusicItem] { try decode([MusicItem].self, i[key]) }
        func ids(_ key: String) -> Set<String> { Set(i[key] as? [String] ?? []) }
        let limit = i["limit"] as? Int
        switch op {
        case "home-row-visible", "toggle-home-row":
            let key = i["key"] as! String
            var prefs = try decode(HomePreferences.self, i["preferences"])
            if op == "home-row-visible" { return prefs.isHomeRowVisible(key) }
            prefs.toggleHomeRowVisibility(key)
            return ["visible": prefs.isHomeRowVisible(key), "optionalRows": prefs.optionalRows.sorted(), "hidden": prefs.hidden.sorted()] as Row
        case "movie-recommendation-title":
            return Catalog.movieRecommendationTitle(type: i["type"] as! String, baseline: i["baseline"] as? String)
        case "movie-recommendation-rows":
            let recommendations = try decode([MovieRecommendation].self, i["recommendations"])
            return Catalog.movieRecommendationRows(recommendations, maxRows: i["maxRows"] as? Int ?? 2, maxItems: i["maxItems"] as? Int ?? 12)
                .map { ["key": $0.id, "title": $0.title, "ids": $0.items.map(\.id)] as Row }
        case "top-genres": return try Catalog.topGenresFromHistory(items("history"), limit: limit ?? 2)
        case "unwatched-genre-picks": return try Catalog.unwatchedGenrePicks(items("items"), excluding: ids("excludeIds")).map(\.id)
        case "continue-series-ids":
            return try Catalog.continueSeriesIDs(nextUp: items("nextUp"), played: items("playedEpisodes"),
                                                 resume: items("resume"), hidden: ids("hiddenSeries"))
        case "continue-series-items":
            return try Catalog.continueSeriesItems(items("series"), active: ids("activeResumeSeriesIds")).map(\.id)
        case "top-cast":
            return try Catalog.topCastFromHistory(items("history"), limit: limit ?? 16, perTitle: i["perTitle"] as? Int ?? 2).map {
                ["id": $0.person.id, "name": $0.person.name, "caption": $0.caption, "hasImage": $0.person.imageTags["Primary"] != nil,
                 "heroId": $0.hero.id] as Row
            }
        case "search-suggestions":
            return try Catalog.searchSuggestions(items("suggestions"), popular: items("popularUnwatched"), nextUp: items("nextUp")).map(\.id)
        case "music-most-played-albums": return try Catalog.mostPlayed(.albums, tracks: music("tracks"))
        case "music-most-played-artists": return try Catalog.mostPlayed(.artists, tracks: music("tracks"))
        case "music-instant-mix-seed":
            return try nullable(Catalog.instantMixSeed(played: music("played"), favorites: music("favorites"), recentAlbums: music("recentAlbums"))?.id)
        default: throw failure(op)
        }
    }
}

extension CatalogPorts {
    static func detail(_ op: String, _ i: Row) throws -> Any {
        func item() throws -> MediaItem { try decode(MediaItem.self, i["item"]) }
        func flag(_ key: String) -> Bool { i[key] as? Bool ?? false }
        switch op {
        case "detail-action-slots":
            return CatalogRules.detailActionSlots(itemType: i["itemType"] as! String, isMissing: flag("isMissing"),
                hasProgress: flag("hasProgress"), playsAgain: flag("playsAgain"), playbackReturn: flag("playbackReturn"),
                canDownload: flag("canDownload"), canFindSubtitles: flag("canFindSubtitles"), hasTrailer: flag("hasTrailer"),
                pending: flag("pending"), canShuffle: flag("canShuffle")).map { ["target": $0.target, "presentation": $0.presentation.rawValue] }
        case "detail-media-facts":
            let source = try (i["source"] as? Row).map { try decode(MediaSource.self, $0) }
            let facts = DetailMediaFacts(source: source, preferredLanguage: i["preferredLanguage"] as! String,
                                         captionLanguage: i["captionLanguage"] as? String)
            func summary(_ value: DetailMediaFacts.Summary?) -> Any {
                nullable(value.map { ["label": $0.label, "others": $0.others, "text": $0.text] as Row })
            }
            return ["badges": facts.badges, "audio": summary(facts.audio), "subtitle": summary(facts.subtitle), "spoken": facts.spoken] as Row
        case "detail-credits", "detail-credits-choices":
            let choices = try CatalogRules.detailCreditsChoices(decode([PersonCredit].self, i["people"]))
            return op == "detail-credits" ? nullable(choices.first) : choices
        case "detail-tagline": return nullable(CatalogRules.detailTagline(i["taglines"] as! [String]))
        case "resume-progress":
            guard let progress = try CatalogRules.resumeProgress(item()) else { return NSNull() }
            return ["fraction": Double((progress.fraction * 1000).rounded(.toNearestOrEven)) / 1000,
                    "remaining": nullable(progress.remaining)] as Row
        case "player-strip":
            return try nullable(Catalog.playerStrip(item: item(), chapters: i["chapters"] as! Int, alone: flag("alone"), inList: flag("inList"))?.rawValue)
        case "series-years": return try nullable(item().seriesYears)
        case "series-network": return try nullable(item().seriesNetwork)
        case "person-facts": return try nullable(item().personFacts(today: i["today"] as! String))
        case "person-credit": return try nullable(decode(PersonCredit.self, i["person"]).credit)
        case "trailer-thumbnail": return nullable(Catalog.trailerThumbnail(i["url"] as! String))
        case "episode-marker": return try nullable(item().episodeMarker)
        case "episode-title": return try item().displayEpisodeTitle
        case "numbered-episode-title": return try item().numberedEpisodeTitle
        case "air-date": return try nullable(item().airDateLabel)
        case "next-caption": return try item().nextCaption
        case "card-caption": return try nullable(item().cardCaption)
        case "catalog-announcement": return try CatalogRules.announcement(item())
        case "home-card-subtitle": return try nullable(Catalog.homeCardSubtitle(item: item(), caption: i["caption"] as? String, library: i["library"] as? String))
        case "server-text": return ServerText.clean(i["text"] as! String)
        case "server-text-item":
            let decoded = try item()
            return ["name": decoded.name, "overview": nullable(decoded.overview), "taglines": decoded.taglines,
                    "people": decoded.people.map { $0.name + " / " + ($0.role ?? "null") }] as Row
        case "detail-play-label", "detail-primary-label":
            let play = try (i["playItem"] as? Row).map { try decode(MediaItem.self, $0) }
            if op == "detail-play-label" { return try CatalogRules.detailPlayLabel(item: item(), playItem: play, finished: flag("finished")) }
            return try CatalogRules.detailPrimaryLabel(item: item(), playItem: play, finished: flag("finished"))
        case "chapter-cards":
            return try Catalog.chapterCards(decode([Chapter].self, i["chapters"])).map {
                ["index": $0.index, "name": $0.name, "start": $0.start] as Row
            }
        case "chapter-art-source": return try item().chapterArtSource(at: i["chapterIndex"] as! Int).rawValue
        case "chapter-row-times-only": return try item().chapterRowTimesOnly
        case "chapter-fallback-backdrop":
            return try nullable(item().chapterFallbackBackdrop.map { ["itemId": $0.itemId, "type": $0.type, "tag": $0.tag] })
        case "filmography-rows":
            return try Catalog.filmographyRows(decode([MediaItem].self, i["items"])).map { group in
                var result = ["title": group.title, "ids": group.items.map(\.id)] as Row
                if !group.captions.isEmpty { result["captions"] = group.captions }
                var art: [String: String] = [:]
                for item in group.items where item.imageTags["Primary"] != nil { art[item.id] = item.imageTags["Primary"] }
                if !art.isEmpty { result["art"] = art }
                return result
            }
        default: throw failure(op)
        }
    }
}

extension CatalogPorts {
    static func music(_ op: String, _ i: Row) throws -> Any {
        switch op {
        case "music-landing-request":
            guard let shelf = MusicCatalog.Shelf(rawValue: i["shelf"] as! String) else { throw failure(op) }
            let request = MusicCatalog.landing(shelf, library: i["library"] as! String)
            return ["path": request.path].merging(request.parameters.filter {
                ["sortBy", "sortOrder", "includeItemTypes"].contains($0.key)
            }) { a, _ in a }
        case "browse", "letter":
            guard let section = MusicSection(rawValue: i["section"] as! String) else { throw failure(op) }
            let filter = MusicFilter(favorites: i["favorites"] as? Bool ?? false, genreID: i["genre"] as? String, decade: i["decade"] as? Int)
            if op == "letter" {
                return MusicCatalog.letterRequest(i["letter"] as! String, section: section, library: "lib", filter: filter).json
            }
            guard let sort = MusicSort(rawValue: i["sort"] as! String) else { throw failure(op) }
            return MusicCatalog.browse(section, library: "lib", sort: sort, filter: filter, start: i["start"] as? Int ?? 0).json
        case "letter-at", "letter-starts":
            let starts = MusicCatalog.letterStarts(before: i["before"] as! [Int], total: i["total"] as! Int)
            if op == "letter-at" { return nullable(MusicCatalog.letter(at: i["index"] as! Int, starts: starts)) }
            return starts
        case "photo-artists": return try MusicCatalog.photoArtists(decode(MusicItem.self, i["item"]))
        case "artist-photo":
            return try nullable(MusicCatalog.artistPhoto(decode(MediaItem.self, i["item"])).map {
                ["itemId": $0.itemId, "type": $0.type, "tag": $0.tag]
            })
        case "lyrics":
            guard let lyrics = try MusicLyrics(decode(LyricsResponse.self, i["body"])) else { return NSNull() }
            let lines = lyrics.lines.map { ["startMs": nullable($0.startMs), "text": $0.text] as Row }
            return ["synced": lyrics.synced, "lines": lines] as Row
        case "lyric-line-at":
            return try MusicLyrics.line(at: (i["positionMs"] as! NSNumber).int64Value, starts: decode([Int64?].self, i["starts"]))
        default: throw failure(op)
        }
    }
}

extension CatalogPorts {
    static func browse(_ op: String, _ i: Row) throws -> Any {
        switch op {
        case "playlist-collage":
            let item = try decode(MediaItem.self, i["item"])
            let tiles = try Catalog.playlistCollage(decode([MediaItem].self, i["children"])).map { "\($0.itemId)/\($0.type)/\($0.tag)" }
            return ["needsCollage": item.needsPlaylistCollage, "tiles": tiles] as Row
        case "library-tabs":
            return ["tabs": Catalog.libraryTabs(collectionType: i["collectionType"] as? String, collections: i["collections"] as? Int,
                                                genres: i["genres"] as? Int).map(\.rawValue)]
        case "library-rail-icon": return ["icon": Catalog.libraryRailIcon(collectionType: i["collectionType"] as? String, name: i["name"] as? String)]
        case "library-tab-count":
            return ["count": nullable(Catalog.libraryTabCount(heldAny: i["heldAny"] as! Bool, total: i["total"] as! Int, settled: i["settled"] as! Bool))]
        case "letter-rail-shown":
            return ["shown": Catalog.letterRailShown(sortBy: i["sortBy"] as! String, available: i["available"] as! [String], total: i["total"] as? Int)]
        case "grid-strip-detail": return GridNavigation.stripDetail(sortBy: i["sortBy"] as! String, descending: i["descending"] as! Bool)
        case "grid-position-label": return nullable(GridNavigation.positionLabel(focusedIndex: i["focusedIndex"] as! Int, total: i["total"] as! Int))
        case "grid-sort-fields": return GridNavigation.sorts.map { $0.0 }
        case "sort-has-direction": return GridNavigation.sortHasDirection(i["sortBy"] as! String)
        case "voice-search-query": return nullable(Catalog.voiceSearchQuery(i["results"] as? [String]))
        default: throw failure(op)
        }
    }
}
