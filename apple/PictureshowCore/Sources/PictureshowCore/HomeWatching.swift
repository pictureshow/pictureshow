// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct HomeWatchingEvidence: Decodable, Sendable, Equatable {
    public var series: [MediaItem] = []
    public var history: [MediaItem] = []
    /// Next episode ID to the last time its show was watched, read before the row is shown.
    public var showWatched: [String: String] = [:]
    public init(series: [MediaItem] = [], history: [MediaItem] = [], showWatched: [String: String] = [:]) {
        self.series = series
        self.history = history
        self.showWatched = showWatched
    }
    enum CodingKeys: String, CodingKey { case series, history, showWatched }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        series = try c.decodeIfPresent([MediaItem].self, forKey: .series) ?? []
        history = try c.decodeIfPresent([MediaItem].self, forKey: .history) ?? []
        showWatched = try c.decodeIfPresent([String: String].self, forKey: .showWatched) ?? [:]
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

    fileprivate var watchingDate: WatchingDate? { parseWatchingDate(userData.lastPlayedDate) }
}

// Compare the sub-millisecond part as well. Jellyfin writes seven fractional digits.
private typealias WatchingDate = (Int64, Int)
private func parseWatchingDate(_ value: String?) -> WatchingDate? {
    guard let text = value?.trimmingCharacters(in: .whitespacesAndNewlines),
          let millis = LiveRules.instant(text) else { return nil }
    let fraction = text.firstIndex(where: { $0 == "." || $0 == "," }).map {
        String(text[text.index(after: $0)...].prefix(while: { $0.isNumber }))
    } ?? ""
    let tail = String((fraction + "000000000").dropFirst(3).prefix(6))
    return (millis, Int(tail) ?? 0)
}

private func mergeByActivity(_ row: [MediaItem], _ joining: [MediaItem],
                             joiningDate: (MediaItem) -> WatchingDate? = \.watchingDate) -> [MediaItem] {
    var dates: [String: WatchingDate] = [:]
    for item in row { dates[item.id] = item.watchingDate }
    for item in joining { dates[item.id] = joiningDate(item) }
    var merged = row
    for item in joining {
        guard let at = dates[item.id] else { continue }
        let older = merged.firstIndex { dates[$0.id].map { $0 < at } == true }
        merged.insert(item, at: older ?? merged.count)
    }
    return merged + joining.filter { dates[$0.id] == nil }
}

/// What "Remove from Continue watching" writes (HOME-32). Neither part touches played, the play count or the favorite.
public struct WatchingRemoval: Encodable, Equatable, Sendable {
    /// The new resume point, or nil when the title hadn't been started (a next episode).
    public var positionTicks: Int64?
    /// The show that stays out, and when it was last watched.
    public var seriesId, lastWatched: String?

    /// `showLastWatched` is the date of the show's most recently played episode; blank when it has none.
    public init(_ item: MediaItem, showLastWatched: String?) {
        positionTicks = item.isResumable ? 0 : nil
        seriesId = item.watchingSeries
        guard seriesId != nil else { return }
        lastWatched = [item.userData.lastPlayedDate, showLastWatched].compactMap { $0?.trimmingCharacters(in: .whitespacesAndNewlines) }
            .compactMap { text in parseWatchingDate(text).map { ($0, text) } }.max { $0.0 < $1.0 }?.1 ?? ""
    }

    /// The place Put back writes: the one that was taken out, and only while nothing has happened to the title since. One
    /// watched to its end also has no place, and an old one would make it unfinished again.
    public static func placeToPutBack(before: MediaItem, now: MediaItem) -> Int64? {
        let place = before.userData.playbackPositionTicks
        return place > 0 && now.userData.playbackPositionTicks <= 0 && !watchedSince(before.userData, now.userData) ? place : nil
    }

    /// Whether a title was finished between being taken out and now: it is watched, and newly so. Writing the place moves none of
    /// these, marking it watched sets the mark, and a start moves the date and the count but not the mark, so one stopped in its
    /// first moments isn't finished.
    public static func watchedSince(_ before: ItemUserData, _ now: ItemUserData) -> Bool {
        now.played && (!before.played || playedSince(before, now))
    }

    /// Whether it was at least started again since.
    public static func playedSince(_ before: ItemUserData, _ now: ItemUserData) -> Bool {
        if (now.playCount ?? 0) > (before.playCount ?? 0) { return true }
        guard let latest = parseWatchingDate(now.lastPlayedDate) else { return false }
        return parseWatchingDate(before.lastPlayedDate).map { latest > $0 } ?? true
    }
}

extension MediaItem {
    /// HOME-32: a show taken out of Continue watching stays out, its next episode and its other started episodes included, until
    /// something of it is watched after that. Both dates are the server's, so no clock of ours can bring it back or lose it.
    func isPutAway(_ preferences: HomePreferences, _ evidence: HomeWatchingEvidence) -> Bool {
        guard let series = watchingSeries, let since = preferences.putAway[series] else { return false }
        guard let watched = isResumable ? watchingDate : nextDate(evidence) else { return true }
        guard let since = parseWatchingDate(since) else { return false }
        return watched <= since
    }

    /// When the show a next episode belongs to was last watched.
    fileprivate func nextDate(_ evidence: HomeWatchingEvidence) -> WatchingDate? {
        guard let show = parseWatchingDate(evidence.showWatched[id]) else { return watchingDate }
        if let own = watchingDate, own > show { return own }
        return show
    }
}

extension Catalog {
    /// The put-away shows something has been watched of since, which Home then forgets.
    public static func showsWatchedAgain(rows: [HomeRow], preferences: HomePreferences, evidence: HomeWatchingEvidence) -> Set<String> {
        guard !preferences.putAway.isEmpty else { return [] }
        return Set(rows.filter { ["resume", "nextup"].contains($0.id) }.flatMap(\.items)
            .filter { !$0.isPutAway(preferences, evidence) }.compactMap(\.watchingSeries).filter { preferences.putAway[$0] != nil })
    }

    /// Where the two rows stand apart (a library's Recommended page): `next` without the shows `resume` already holds. As on Home,
    /// a show whose resume is older than a later episode the viewer has started keeps that episode.
    public static func nextUpBesideResume(resume: [MediaItem], next: [MediaItem]) -> [MediaItem] {
        var latest: [String: MediaItem] = [:]
        for item in resume {
            guard let series = item.watchingSeries else { continue }
            if let held = latest[series] {
                guard let a = item.watchingDate, let b = held.watchingDate, a > b else { continue }
            }
            latest[series] = item
        }
        let ids = Set(resume.map(\.id))
        return next.filter { item in
            if ids.contains(item.id) { return false }
            guard let held = item.watchingSeries.flatMap({ latest[$0] }) else { return true }
            return HomeWatchingEvidence().supersedes(held, next: item)
        }
    }

    /// HOME-33: the words under a card in place of its own: the row's caption ("Next · S1 E2"), else, in a row of started titles,
    /// what is left of a film ("1h 51m left"). An episode keeps its code: with the time as well, a phone would cut it off.
    public static func homeCardCaption(row: String, item: MediaItem, caption: String?) -> String? {
        if let caption { return caption }
        guard ["watching", "resume", "rec:resume"].contains(row), ["Movie", "Video", "MusicVideo"].contains(item.type) else { return nil }
        return CatalogRules.timeLeft(item)
    }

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
        let active = latest(resume, preferResume: false).filter { item in
            guard let series = key(item), let suggestion = nextBySeries[series] else { return true }
            return !evidence.supersedes(item, next: suggestion)
        }
        let series = Set(active.compactMap(key))
        let ids = Set(active.map(\.id))
        let candidates = nextItems.filter { !ids.contains($0.id) && key($0).map(series.contains) != true }
        let resumed = mergeByActivity(active, candidates.filter(\.isResumable))
        let upcoming = candidates.filter { !$0.isResumable }
        var captions: [String: String] = [:]
        for item in upcoming {
            // For translators: on the card of the episode that comes next: "Next · S1 E2".
            captions[item.id] = [trIn("next episode", "Next"), item.type == "Episode" ? item.episodeMarker : nil].compactMap { $0 }.joined(separator: " · ")
        }
        let combined = mergeByActivity(resumed, upcoming) { item in
            item.nextDate(evidence)
        }
        var seen = Set<String>()
        return HomeRow(id: "watching", title: tr("Continue watching"), items: combined.filter { seen.insert($0.id).inserted }, wide: true, captions: captions)
    }
}
