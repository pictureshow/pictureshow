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

    /// CAT-06b: the episode a show's page is about. A show opens on the season the viewer is in and Play starts what the show
    /// plays next; once the viewer opens another season, the page is about that one, as `seasonPageEpisode`.
    public static func showPageEpisode(title: MediaItem?, season: MediaItem?, episodes: [MediaItem], shownID: String?, nextUp: [MediaItem]) -> MediaItem? {
        guard title?.type == "Series" else { return seasonPageEpisode(season: season ?? title, episodes: episodes, shownID: shownID, nextUp: nextUp) }
        if let shown = episodes.first(where: { $0.id == shownID && !$0.isMissing }) { return shown }
        let next = nextUp.first
        let elsewhere = season != nil && next?.seasonId != nil && next?.seasonId != season?.id
        return elsewhere && !episodes.isEmpty
            ? detailPlayItem(item: season, nextUp: nextUp, episodes: episodes)
            : detailPlayItem(item: title, nextUp: nextUp, episodes: episodes)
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
    public static func listQueue(_ titles: [MediaItem], from: Int = 0, limit: Int = queueLimit) -> [MediaItem] {
        var queue: [MediaItem] = []
        for title in titles.dropFirst(max(0, from)) where title.playsInList && queue.last?.id != title.id {
            queue.append(title)
            if queue.count == limit { break }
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
        switch kinds.count == 1 && items.count >= total ? kinds.first : nil {
        case "Movie": return trn(total, "{n} movie", "{n} movies")
        case "Episode": return trn(total, "{n} episode", "{n} episodes")
        case "Series": return trn(total, "{n} show", "{n} shows")
        case "Video", "MusicVideo": return trn(total, "{n} video", "{n} videos")
        default: return trn(total, "{n} title", "{n} titles")
        }
    }

    /// How long a list runs, "33h 44m"; empty when unknown. Unlike a title's own length it has no one-day ceiling.
    public static func listLengthLabel(_ ticks: Int64) -> String {
        let minutes = (ticks + 300_000_000) / 600_000_000
        if minutes <= 0 { return "" }
        if minutes < 60 { return CatalogRules.hoursMinutes(0, minutes) }
        if minutes % 60 == 0 || minutes >= 6_000 { return CatalogRules.hoursMinutes((minutes + 30) / 60, 0) }
        return CatalogRules.hoursMinutes(minutes / 60, minutes % 60)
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

/// BROWSE-06: reads a list as it plays, a part at a time. A show, season or collection inside it plays as its episodes and titles,
/// in its place, all of them. A part the server couldn't give is never jumped over: the reading has stalled there and is asked
/// again from the same place.
public struct ListReader: Sendable {
    private let titles: [MediaItem]
    /// Everything read so far.
    public private(set) var out: [MediaItem] = []
    private var next = 0, offset = 0, playable = 0
    private var specials: [MediaItem] = []
    private var begun = false
    public private(set) var stalled = false
    public var finished: Bool { next >= titles.count }
    /// With nothing to play before it, a part that can't be read fails the start.
    public var failed: Bool { stalled && playable == 0 }

    public init(_ titles: [MediaItem]) { self.titles = titles }

    /// What to ask the server for next; nil once `count` titles that can play are here, the list has ended, or it has stalled.
    public mutating func wanted(_ count: Int) -> (title: MediaItem, offset: Int)? {
        while !stalled, !finished, playable < count {
            let title = titles[next]
            if title.isFolder || ["Series", "Season", "BoxSet"].contains(title.type) { return (title, offset) }
            add([title])
            next += 1
        }
        return nil
    }

    /// The answer to `wanted`; nil when the server couldn't say.
    public mutating func take(_ page: ItemPage?) {
        guard let page else { stalled = true; return }
        offset += page.items.count
        let found = page.items.filter { !$0.isMissing }
        // Specials would come first, before a show has begun; a show of nothing else still plays them.
        let early = titles[next].type == "Series" ? found.filter { $0.parentIndexNumber == 0 } : []
        let own = titles[next].type == "Series" ? found.filter { $0.parentIndexNumber != 0 } : found
        specials += early
        begun = begun || !own.isEmpty
        add(own)
        if page.items.isEmpty || offset >= page.totalRecordCount {
            if !begun { add(specials) }
            next += 1; offset = 0; specials = []; begun = false
        }
    }

    /// The next `wanted` asks for the same part once more.
    public mutating func again() { stalled = false }

    private mutating func add(_ items: [MediaItem]) {
        out += items
        playable += items.count { $0.playsInList }
    }
}

/// The titles the player goes through, and where it stands among them.
public final class PlayingList {
    public private(set) var titles: [MediaItem]
    public let name: String?
    /// The rest of the list, read on while its first titles play.
    public private(set) var rest: ListReader?
    /// What follows the last title here couldn't be read.
    public private(set) var cutShort = false
    private var ids: [String]
    private var at = 0
    /// Where the title last on screen stands.
    public var current: Int { at }
    private var chosen: Int?

    public init(_ titles: [MediaItem], name: String? = nil, rest: ListReader? = nil) {
        self.titles = titles; self.name = name
        self.rest = rest?.finished == true ? nil : rest
        ids = titles.map(\.id)
    }

    /// Months of watching; only so that a broken answer can't be read for ever.
    public static let longest = 10_000

    /// `reader` has gone on; what it holds begins with the titles already here. True when there is more to play than before.
    public func grow(_ reader: ListReader) -> Bool {
        let all = Catalog.listQueue(reader.out, limit: Self.longest), more = all.count > titles.count
        if more { titles = all; ids = all.map(\.id) }
        rest = reader.finished || all.count >= Self.longest ? nil : reader
        return more
    }

    /// The server can't be asked any longer.
    public func cut() { rest = nil; cutShort = true }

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
    /// Reads on until `count` titles can play, the list ends, or the server can't give the next part.
    public func read(_ reader: ListReader, account: Account, upTo count: Int) async throws -> ListReader {
        var reader = reader
        reader.again()
        while let (title, offset) = reader.wanted(count) {
            let shows = ["Series", "Season"].contains(title.type)
            do {
                reader.take(try await browsePage(account: account, parentID: title.id, startIndex: offset, limit: 200,
                                                 sortBy: shows ? "ParentIndexNumber,IndexNumber,SortName" : "", recursive: true,
                                                 includeItemTypes: shows ? "Episode" : "Movie,Episode,Video"))
            } catch ClientError.invalidCredentials { throw ClientError.invalidCredentials }
            catch {
                try Task.checkCancellation()
                reader.take(nil)
            }
        }
        return reader
    }
}

private extension String {
    var nilIfBlankTitle: String? { trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : self }
}
