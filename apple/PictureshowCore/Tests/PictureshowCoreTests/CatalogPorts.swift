// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
@testable import PictureshowCore

enum CatalogPorts {
    typealias Row = [String: Any]

    static func run(_ suite: String, _ op: String, _ vector: Row, _ document: Row) throws -> Any {
        guard let input = vector["input"] as? Row else { throw failure(op) }
        switch suite {
        case "personal-discovery": return try personal(op, input)
        default: throw failure(op)
        }
    }

    static func failure(_ op: String) -> NSError { NSError(domain: "Invalid catalog vector \(op)", code: 1) }

    static func decode<T: Decodable>(_ type: T.Type, _ value: Any?) throws -> T {
        guard let value else { throw failure("missing input") }
        return try JSONDecoder().decode(type, from: JSONSerialization.data(withJSONObject: value))
    }

    static func nullable<T>(_ value: T?) -> Any { value as Any? ?? NSNull() }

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
