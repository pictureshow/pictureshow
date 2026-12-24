// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// One row of a collection's page: titles of one kind. `types` is what a page of the row alone asks the server for.
public struct TitleKindRow: Identifiable, Equatable, Sendable {
    public let id: String
    public let title: String
    public let types: [String]
    public let items: [MediaItem]
}

/// The rules of `title-lists.json`: which episode a season page is about, and how playlists and collections play.
extension Catalog {
    /// CAT-06b: the episode a season page names, plays and marks: the one the viewer last rested on, else the one the season plays.
    public static func seasonPageEpisode(season: MediaItem?, episodes: [MediaItem], shownID: String?, nextUp: [MediaItem]) -> MediaItem? {
        guard let season, season.type == "Season" else { return nil }
        return episodes.first { $0.id == shownID && !$0.isMissing } ?? detailPlayItem(item: season, nextUp: nextUp, episodes: episodes)
    }

    /// CAT-06a: a series page's Next up without the episode its Play button already names.
    public static func seriesNextUp(_ nextUp: [MediaItem], playing: String?) -> [MediaItem] {
        nextUp.filter { $0.id != playing }
    }

    private static let titleKinds: [(String, String, [String])] = [
        ("movies", "Movies", ["Movie"]), ("shows", "Shows", ["Series"]), ("seasons", "Seasons", ["Season"]),
        ("episodes", "Episodes", ["Episode"]), ("videos", "Videos", ["Video", "MusicVideo", "Trailer"]),
        ("collections", "Collections", ["BoxSet"]), ("playlists", "Playlists", ["Playlist"]),
        ("albums", "Albums", ["MusicAlbum"]), ("songs", "Songs", ["Audio"]),
    ]

    /// BROWSE-12: a collection's titles by kind, films first, each row in the order the server gave. The rest comes last under "More".
    public static func collectionRows(_ items: [MediaItem]) -> [TitleKindRow] {
        var rows = titleKinds.map { key, title, types in
            TitleKindRow(id: key, title: title, types: types, items: items.filter { types.contains($0.type) })
        }
        let known = Set(titleKinds.flatMap(\.2))
        let rest = items.filter { !known.contains($0.type) }
        var seen = Set<String>()
        rows.append(TitleKindRow(id: "more", title: "More", types: rest.map(\.type).filter { seen.insert($0).inserted }, items: rest))
        return rows.filter { !$0.items.isEmpty }
    }

    /// BROWSE-06: what plays when a list starts at `from`: that title and everything after it, in order. Missing episodes and
    /// what isn't video are passed over, and a title listed twice in a row plays once.
    public static func listQueue(_ titles: [MediaItem], from: Int = 0) -> [MediaItem] {
        var queue: [MediaItem] = []
        for title in titles.dropFirst(max(0, from)) where title.playsInList && queue.last?.id != title.id {
            queue.append(title)
            if queue.count == queueLimit { break }
        }
        return queue
    }

    /// BROWSE-06: where a list stands once `playing` is on screen, looking on from `at`. A title from somewhere else leaves the place where it was.
    public static func listPlace(queue: [String], at: Int, playing: String) -> Int {
        queue.indices.dropFirst(max(0, at)).first { queue[$0] == playing } ?? at
    }

    /// "21 movies", "209 episodes", or "133 titles" where kinds mix or `total` counts more than is loaded here.
    public static func listCountLabel(_ items: [MediaItem], total: Int) -> String {
        let kinds = Set(items.map(\.type))
        let noun: String
        switch kinds.count == 1 && items.count >= total ? kinds.first : nil {
        case "Movie": noun = "movie"
        case "Episode": noun = "episode"
        case "Series": noun = "show"
        case "Video", "MusicVideo": noun = "video"
        default: noun = "title"
        }
        return total == 1 ? "1 \(noun)" : "\(total) \(noun)s"
    }

    /// How long a list runs, "33h 44m"; empty when unknown. Unlike a title's own length it has no one-day ceiling.
    public static func listLengthLabel(_ ticks: Int64) -> String {
        let minutes = (ticks + 300_000_000) / 600_000_000
        if minutes <= 0 { return "" }
        if minutes < 60 { return "\(minutes)m" }
        if minutes % 60 == 0 || minutes >= 6_000 { return "\((minutes + 30) / 60)h" }
        return "\(minutes / 60)h \(minutes % 60)m"
    }

    /// PLAY-67: what the player's strip under its buttons holds.
    public enum PlayerStrip: String, Sendable { case episodes = "Episodes", chapters = "Chapters", titles = "Titles" }

    /// In a playlist or collection, the titles of that list; by itself an episode offers its season, anything else its chapters,
    /// from two up. A group or a player away from the server (`alone` false) can't change episodes.
    public static func playerStrip(item: MediaItem, chapters: Int, alone: Bool = true, inList: Bool = false) -> PlayerStrip? {
        if alone && inList { return .titles }
        if alone, item.type == "Episode", item.seriesId?.nilIfBlankTitle != nil, item.seasonId?.nilIfBlankTitle != nil { return .episodes }
        return chapters >= 2 ? .chapters : nil
    }
}

extension MediaItem {
    /// Whether a list can start this title in the video player.
    public var playsInList: Bool { !isFolder && !isMissing && ["Movie", "Episode", "Video", "MusicVideo"].contains(type) }
}

/// The titles the player goes through, and where it stands among them.
public final class PlayingList {
    public let titles: [MediaItem]
    public let name: String?
    private let ids: [String]
    private var at = 0
    /// Where the title last on screen stands.
    public var current: Int { at }
    private var chosen: Int?

    public init(_ titles: [MediaItem], name: String? = nil) {
        self.titles = titles; self.name = name
        ids = titles.map(\.id)
    }

    /// The title after `playing`; nil after the last, where the viewing ends.
    public func after(_ playing: String) -> MediaItem? {
        let next = place(of: playing) + 1
        return titles.indices.contains(next) ? titles[next] : nil
    }

    /// Where `playing` stands in the list.
    @discardableResult public func place(of playing: String) -> Int {
        if let picked = chosen, ids.indices.contains(picked), ids[picked] == playing { chosen = nil; at = picked }
        else { at = Catalog.listPlace(queue: ids, at: at, playing: playing) }
        return at
    }

    /// The viewer picked the title at `place`, also an earlier one; the list goes on from there once it is on screen.
    public func choose(_ place: Int) { chosen = place }
}

extension JellyfinClient {
    /// A show, season or collection inside a list plays as its episodes and titles, in its place.
    public func expandedList(account: Account, _ titles: [MediaItem]) async throws -> [MediaItem] {
        var all: [MediaItem] = []
        for title in titles {
            if all.filter(\.playsInList).count >= Catalog.queueLimit { break }
            guard title.isFolder || ["Series", "Season", "BoxSet"].contains(title.type) else { all.append(title); continue }
            let shows = ["Series", "Season"].contains(title.type)
            var inside: [MediaItem] = [], regular: [MediaItem] = [], read = 0
            repeat {
                let page = try await browsePage(account: account, parentID: title.id, startIndex: read, limit: 200,
                                                sortBy: shows ? "ParentIndexNumber,IndexNumber,SortName" : "", recursive: true,
                                                includeItemTypes: shows ? "Episode" : "Movie,Episode,Video")
                read += page.items.count
                inside += page.items.filter { !$0.isMissing }
                // Specials would come first, before a show has begun; a show of nothing else still plays them.
                regular = inside.filter { $0.parentIndexNumber != 0 || title.type != "Series" }
                if page.items.isEmpty || read >= page.totalRecordCount { break }
            } while regular.count < Catalog.queueLimit
            all += regular.isEmpty ? inside : regular
        }
        return all
    }
}

private extension String {
    var nilIfBlankTitle: String? { trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : self }
}
