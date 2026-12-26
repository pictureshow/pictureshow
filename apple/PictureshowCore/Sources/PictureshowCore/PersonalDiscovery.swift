// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension HomePreferences {
    public static var optionalHomeRows: [(String, String)] {
        [
            ("personal:because-you-watched", tr("Because you watched")),
            ("personal:top-genres", tr("Unwatched in your top genres")),
            ("personal:continue-series", tr("Continue this series")),
            // For translators: a heading over pictures of the actors in what this viewer watches.
            ("personal:people", tr("Cast you watch"))
        ]
    }

    public func isHomeRowVisible(_ key: String) -> Bool {
        !hidden.contains(key) && (!Self.optionalHomeRows.contains { $0.0 == key } || optionalRows.contains(key))
    }

    public mutating func toggleHomeRowVisibility(_ key: String) {
        let visible = isHomeRowVisible(key)
        if Self.optionalHomeRows.contains(where: { $0.0 == key }) {
            if visible { optionalRows.remove(key) } else { optionalRows.insert(key) }
        }
        if visible { hidden.append(key) } else { hidden.removeAll { $0 == key } }
    }
}

public struct MovieRecommendation: Decodable, Sendable {
    public let items: [MediaItem]?
    public let type: String?
    public let baseline: String?
    public let categoryID: String?
    enum CodingKeys: String, CodingKey {
        case items = "Items", type = "RecommendationType", baseline = "BaselineItemName", categoryID = "CategoryId"
    }
}

public struct WatchedCredit: Sendable {
    public let person: MediaItem
    public let caption: String
    public let hero: MediaItem
}

private extension String {
    var cleaned: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}

private extension Array where Element == MediaItem {
    func distinctAvailable(_ keep: (MediaItem) -> Bool = { _ in true }) -> [MediaItem] {
        var seen = Set<String>()
        return filter { !$0.isMissing && keep($0) && seen.insert($0.id).inserted }
    }
}

private struct DiscoveryRanking {
    private var order: [String] = []
    private var counts: [String: Int] = [:]

    mutating func add(_ key: String, weight: Int = 1) {
        if counts[key] == nil { order.append(key) }
        counts[key, default: 0] += weight
    }

    func ranked(_ limit: Int) -> [String] {
        // Stable sort preserves first encounter for ties.
        Array(order.sorted { counts[$0]! > counts[$1]! }.prefix(max(0, limit)))
    }
}

extension Catalog {
    public static func movieRecommendationTitle(type: String, baseline: String?) -> String {
        guard let title = baseline?.cleaned, !title.isEmpty else { return tr("Recommended for you") }
        switch type {
        case "SimilarToLikedItem": return tr("Because you liked {title}", ["title": title])
        case "HasDirectorFromRecentlyPlayed", "HasLikedDirector": return tr("Directed by {names}", ["names": title])
        case "HasActorFromRecentlyPlayed", "HasLikedActor": return tr("Starring {name}", ["name": title])
        default: return tr("Because you watched {title}", ["title": title])
        }
    }

    public static func movieRecommendationRows(_ categories: [MovieRecommendation], keyPrefix: String = "rec:because",
                                                maxRows: Int = 2, maxItems: Int = 12) -> [HomeRow] {
        guard maxRows > 0, maxItems > 0 else { return [] }
        var seen = Set<String>(), rows: [HomeRow] = []
        for category in categories {
            // Even the overflow of a category reserves its IDs before taking the prefix.
            let items = (category.items ?? []).filter { !$0.isMissing && seen.insert($0.id).inserted }.prefix(maxItems)
            guard !items.isEmpty else { continue }
            let key = maxRows == 1 ? keyPrefix : "\(keyPrefix):\(rows.count)"
            let title = movieRecommendationTitle(type: category.type ?? "", baseline: category.baseline)
            rows.append(HomeRow(id: key, title: title, items: Array(items)))
            if rows.count == maxRows { break }
        }
        return rows
    }

    public static func topGenresFromHistory(_ history: [MediaItem], limit: Int = 2) -> [String] {
        var ranking = DiscoveryRanking(), names: [String: String] = [:]
        for item in history.distinctAvailable() {
            var seen = Set<String>()
            for genre in item.genres.map(\.cleaned) where !genre.isEmpty {
                let key = genre.lowercased()
                guard seen.insert(key).inserted else { continue }
                if names[key] == nil { names[key] = genre }
                ranking.add(key)
            }
        }
        return ranking.ranked(limit).compactMap { names[$0] }
    }

    public static func unwatchedGenrePicks(_ items: [MediaItem], excluding ids: Set<String> = [], limit: Int = 16) -> [MediaItem] {
        Array(items.distinctAvailable { !$0.isWatched && !$0.userData.played && !$0.isResumable && !ids.contains($0.id) }
            .prefix(max(0, limit)))
    }

    public static func continueSeriesIDs(nextUp: [MediaItem], played: [MediaItem], resume: [MediaItem],
                                         hidden: Set<String> = [], limit: Int = 20) -> [String] {
        var seen = hidden.union(resume.compactMap(\.seriesId))
        return Array((nextUp + played).filter { !$0.isMissing }.compactMap(\.seriesId)
            .filter { !$0.cleaned.isEmpty && seen.insert($0).inserted }.prefix(max(0, limit)))
    }

    public static func continueSeriesItems(_ series: [MediaItem], active: Set<String> = [], limit: Int = 16) -> [MediaItem] {
        let picks = series.distinctAvailable {
            $0.type == "Series" && !$0.isWatched && !active.contains($0.id) && ($0.userData.unplayedItemCount ?? 1) > 0
        }
        return Array(picks.sorted {
            ($0.userData.playedPercentage ?? 0) > 0 && ($1.userData.playedPercentage ?? 0) <= 0
        }.prefix(max(0, limit)))
    }

    public static func topCastFromHistory(_ history: [MediaItem], limit: Int = 16, perTitle: Int = 2) -> [WatchedCredit] {
        struct Appearance {
            var person: MediaItem
            var priority: Int
            let hero: MediaItem
            var titles = Set<String>()
        }
        var appearances: [String: Appearance] = [:], order: [String] = []
        let roles = ["Actor", "Director", "GuestStar", "Writer"]
        for title in history.distinctAvailable() {
            var seen = Set<String>()
            for credit in title.people {
                let id = credit.id.cleaned, name = credit.name.cleaned
                guard !name.isEmpty, !id.isEmpty, seen.insert(id).inserted else { continue }
                let priority = roles.firstIndex(of: credit.type ?? "") ?? roles.count
                if appearances[id] == nil {
                    order.append(id)
                    appearances[id] = Appearance(person: MediaItem(id: id, name: name, type: "Person"),
                                                 priority: priority, hero: title)
                }
                if let tag = credit.primaryImageTag, !tag.cleaned.isEmpty, appearances[id]?.person.imageTags["Primary"] == nil {
                    appearances[id]?.person.imageTags["Primary"] = tag
                }
                if appearances[id]!.priority > priority { appearances[id]?.priority = priority }
                appearances[id]?.titles.insert(title.name)
            }
        }
        let sorted = order.compactMap { appearances[$0] }.sorted {
            (-$0.titles.count, -$0.person.imageTags.count, $0.priority) < (-$1.titles.count, -$1.person.imageTags.count, $1.priority)
        }
        var counts: [String: Int] = [:]
        let ranked = sorted.filter { entry in
            guard entry.titles.count == 1 else { return true }
            counts[entry.hero.name, default: 0] += 1
            return counts[entry.hero.name]! <= max(1, perTitle)
        }
        return ranked.prefix(max(0, limit)).map {
            let caption: String
            if $0.titles.count > 1 {
                caption = trn($0.titles.count, "{n} title", "{n} titles")
            } else {
                // For translators: under an actor's face, the one title they are in.
                caption = tr("In {title}", ["title": $0.hero.name])
            }
            return WatchedCredit(person: $0.person, caption: caption, hero: $0.hero)
        }
    }

    public static func searchSuggestions(_ suggestions: [MediaItem], popular: [MediaItem],
                                         nextUp: [MediaItem] = [], limit: Int = 16) -> [MediaItem] {
        var seen: [String: Set<String>] = [:]
        let primary = (suggestions + popular).distinctAvailable { !$0.isWatched }.filter {
            seen[$0.type, default: []].insert($0.name.cleaned.lowercased()).inserted
        }
        return Array((primary.isEmpty ? nextUp.distinctAvailable() : primary).prefix(max(0, limit)))
    }

    public enum MusicRanking { case albums, artists }

    public static func mostPlayed(_ kind: MusicRanking, tracks: [MusicItem], limit: Int = 16) -> [String] {
        var seen = Set<String>(), ranking = DiscoveryRanking()
        for track in tracks where track.isTrack && track.isAvailable && seen.insert(track.id).inserted {
            let credits = track.albumArtists.isEmpty ? track.artists : track.albumArtists
            let ids = kind == .artists ? credits.map(\.id) : [track.track.albumID ?? ""]
            var credited = Set<String>()
            for id in ids.map(\.cleaned) where !id.isEmpty && credited.insert(id).inserted {
                ranking.add(id, weight: max(1, track.playCount))
            }
        }
        return ranking.ranked(limit)
    }

    public static func instantMixSeed(played: [MusicItem], favorites: [MusicItem], recentAlbums: [MusicItem]) -> MusicItem? {
        (played + favorites + recentAlbums).first { $0.isAvailable && !$0.id.cleaned.isEmpty }
    }
}
