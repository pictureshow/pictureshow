// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Optional series identity and viewing history refine collisions after the first Home paint.
public struct HomeWatchingEvidence: Decodable, Sendable, Equatable {
    public var series: [MediaItem] = []
    public var history: [MediaItem] = []
    public init(series: [MediaItem] = [], history: [MediaItem] = []) {
        self.series = series
        self.history = history
    }

    func aliases() -> [String: String] {
        let providers = ["tvdb", "imdb", "tmdb"]
        var values: [String: [String: String]] = [:]
        for item in series where item.type == "Series" {
            for (raw, value) in item.providerIds ?? [:] {
                let key = raw.lowercased()
                let pattern = key == "imdb" ? "^tt[0-9]+$" : "^[1-9][0-9]*$"
                if providers.contains(key), value.range(of: pattern, options: .regularExpression) != nil {
                    values[item.id, default: [:]][key] = value
                }
            }
        }
        var aliases: [String: String] = [:]
        for provider in providers {
            let matching = values.filter { aliases[$0.key] == nil && $0.value[provider] != nil }
            for (id, group) in Dictionary(grouping: matching, by: { $0.value[provider]! }) where group.count > 1 {
                guard providers.allSatisfy({ key in Set(group.compactMap { $0.value[key] }).count <= 1 }) else { continue }
                for entry in group { aliases[entry.key] = "\(provider):\(id)" }
            }
        }
        return aliases
    }

    func supersedes(_ resume: MediaItem, next: MediaItem) -> Bool {
        guard resume.id != next.id, let date = resume.watchingDate else { return false }
        let activity: MediaItem
        if next.isResumable {
            activity = next
        } else {
            guard let season = next.parentIndexNumber, season > 0, let episode = next.indexNumber, episode > 1 else { return false }
            let preceding = history.filter {
                $0.watchingSeries == next.watchingSeries && $0.parentIndexNumber == season &&
                ($0.indexNumberEnd ?? $0.indexNumber) == episode - 1 && $0.userData.played && !$0.isResumable
            }
            guard preceding.count == 1, let previous = preceding.first,
                  previous.indexNumber != resume.indexNumber || previous.parentIndexNumber != resume.parentIndexNumber else { return false }
            activity = previous
        }
        guard activity.id != resume.id, let other = activity.watchingDate else { return false }
        return other > date
    }
}

extension MediaItem {
    var watchingSeries: String? {
        guard type.isEmpty || type == "Episode", let seriesId, !seriesId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        return seriesId
    }

    // Compare the sub-millisecond part as well. Jellyfin writes seven fractional digits.
    fileprivate var watchingDate: (Int64, Int)? {
        guard let text = userData.lastPlayedDate?.trimmingCharacters(in: .whitespacesAndNewlines),
              let millis = LiveRules.instant(text) else { return nil }
        let fraction = text.firstIndex(where: { $0 == "." || $0 == "," }).map {
            String(text[text.index(after: $0)...].prefix(while: { $0.isNumber }))
        } ?? ""
        let tail = String((fraction + "000000000").dropFirst(3).prefix(6))
        return (millis, Int(tail) ?? 0)
    }
}

extension Catalog {
    static func mergedWatching(resume: [MediaItem], next: [MediaItem], evidence: HomeWatchingEvidence) -> HomeRow {
        let aliases = evidence.aliases()
        func key(_ item: MediaItem) -> String? { item.watchingSeries.map { aliases[$0] ?? $0 } }
        func latest(_ items: [MediaItem], preferResume: Bool) -> [MediaItem] {
            var winners: [String: Int] = [:]
            for (index, item) in items.enumerated() {
                guard let series = key(item) else { continue }
                if let previous = winners[series] {
                    let winner = items[previous]
                    if preferResume, item.isResumable != winner.isResumable {
                        guard item.isResumable else { continue }
                    } else {
                        guard let a = item.watchingDate, let b = winner.watchingDate, a > b else { continue }
                    }
                }
                winners[series] = index
            }
            return items.enumerated().compactMap { index, item in key(item).map { winners[$0] != index } == true ? nil : item }
        }
        let nextItems = latest(next, preferResume: true)
        let nextBySeries = Dictionary(uniqueKeysWithValues: nextItems.compactMap { item in key(item).map { ($0, item) } })
        var active = latest(resume, preferResume: false).filter { item in
            guard let series = key(item), let suggestion = nextBySeries[series] else { return true }
            return !evidence.supersedes(item, next: suggestion)
        }
        let series = Set(active.compactMap(key))
        let ids = Set(active.map(\.id))
        let candidates = nextItems.filter { !ids.contains($0.id) && key($0).map(series.contains) != true }
        for item in candidates where item.isResumable {
            let index = item.watchingDate.flatMap { date in active.firstIndex { $0.watchingDate.map { $0 < date } == true } }
            active.insert(item, at: index ?? active.count)
        }
        var captions: [String: String] = [:]
        for item in candidates where !item.isResumable {
            active.append(item)
            captions[item.id] = ["Next", item.type == "Episode" ? item.episodeMarker : nil].compactMap { $0 }.joined(separator: " · ")
        }
        var seen = Set<String>()
        return HomeRow(id: "watching", title: "Continue watching", items: active.filter { seen.insert($0.id).inserted }, wide: true, captions: captions)
    }
}
