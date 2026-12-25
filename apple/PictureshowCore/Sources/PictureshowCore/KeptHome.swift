// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// HOME-31: what Home showed last, kept on this device for one viewer so the next launch opens on it while the normal reads
/// run. A screenful or two, never the whole page, and nothing that could hold an address or a credential.
public struct KeptHome: Equatable, Sendable {
    public var rows: [HomeRow]
    public var evidence: HomeWatchingEvidence
    /// Whether this viewer is offered Live TV, so its tab is there or not from the start.
    public var liveTV: Bool?

    /// Raised whenever what is kept changes shape: a Home kept by another format is ignored once.
    private static let format = 1
    /// Six shelves; Continue watching is read as two rows.
    private static let rowLimit = 7
    private static let cardLimit = 12
    /// Continue watching is the row a viewer walks along first, so more of it is there from the start.
    private static let watchingCardLimit = 24

    /// Nil when `rows` has nothing to open on. The libraries are always kept: Home's own row and the side bar need them.
    public init?(rows: [HomeRow], evidence: HomeWatchingEvidence, liveTV: Bool? = nil) {
        self.liveTV = liveTV
        var left = Self.rowLimit
        self.rows = rows.filter { !$0.items.isEmpty }.compactMap { row in
            if left > 0 { left -= 1 } else if !row.library { return nil }
            let limit = row.library ? Int.max : ["watching", "resume", "nextup"].contains(row.id) ? Self.watchingCardLimit : Self.cardLimit
            let items = row.items.prefix(limit).map(\.asKept), ids = Set(items.map(\.id))
            return HomeRow(id: row.id, title: row.title, items: items, library: row.library, wide: row.wide,
                           captions: row.captions.filter { ids.contains($0.key) }, libraryNames: row.libraryNames.filter { ids.contains($0.key) })
        }
        guard !self.rows.isEmpty else { return nil }
        self.evidence = HomeWatchingEvidence(series: evidence.series.map(\.asEvidence), history: evidence.history.map(\.asEvidence),
                                             showWatched: evidence.showWatched)
    }

    /// Nil rather than a text that would put this viewer's token on disk, whatever field a server hid it in.
    public func encoded(for account: Account) -> Data? {
        let file = File(format: Self.format, viewer: Self.viewer(account), rows: rows.map(Row.init),
                        series: evidence.series, history: evidence.history, showWatched: evidence.showWatched, liveTV: liveTV)
        let encoder = JSONEncoder()
        encoder.outputFormatting = .withoutEscapingSlashes
        guard let data = try? encoder.encode(file) else { return nil }
        let token = account.accessToken
        if !token.isEmpty, data.range(of: Data(token.utf8)) != nil { return nil }
        return data
    }

    /// Another format, another viewer or a damaged file is no kept Home.
    public init?(_ data: Data, for account: Account) {
        guard let file = try? JSONDecoder().decode(File.self, from: data), file.format == Self.format,
              file.viewer == Self.viewer(account), !file.rows.isEmpty else { return nil }
        rows = file.rows.map(\.row)
        liveTV = file.liveTV
        evidence = HomeWatchingEvidence(series: file.series, history: file.history, showWatched: file.showWatched)
    }

    /// A file that turns up under another viewer's name is still not theirs.
    private static func viewer(_ account: Account) -> String { account.server.id + "|" + account.userId }

    private struct File: Codable {
        let format: Int, viewer: String, rows: [Row], series: [MediaItem], history: [MediaItem], showWatched: [String: String], liveTV: Bool?
    }

    private struct Row: Codable {
        let id, title: String, items: [Card], library, wide: Bool, captions, libraryNames: [String: String]
        init(_ row: HomeRow) {
            id = row.id; title = row.title; items = row.items.map(Card.init); library = row.library; wide = row.wide
            captions = row.captions; libraryNames = row.libraryNames
        }
        var row: HomeRow {
            HomeRow(id: id, title: title, items: items.map(\.item), library: library, wide: wide, captions: captions, libraryNames: libraryNames)
        }
    }

    /// A title as the server sent it, with the two facts its own encoding leaves out ("2005 – present").
    private struct Card: Codable {
        let item: MediaItem
        private enum Keys: String, CodingKey { case status = "Status", ended = "EndDate", media = "MediaType" }
        init(_ item: MediaItem) { self.item = item }
        init(from decoder: Decoder) throws { item = try MediaItem(from: decoder) }
        func encode(to encoder: Encoder) throws {
            try item.encode(to: encoder)
            var c = encoder.container(keyedBy: Keys.self)
            try c.encodeIfPresent(item.recordingStatus, forKey: .status)
            try c.encodeIfPresent(item.recordingEndDate, forKey: .ended)
            try c.encodeIfPresent(item.mediaType, forKey: .media)
        }
    }
}

private extension MediaItem {
    /// Everything a card and the picture above it draw. File and stream details can carry addresses with a credential in them.
    var asKept: MediaItem {
        var kept = self
        // The frame at the viewer's place is the picture of a started title's card. It is numbers only.
        kept.trickplay = resumeFrame().map { [$0.source: [String($0.tile.info.width): $0.tile.info]] } ?? [:]
        kept.chapters = []; kept.people = []; kept.mediaSources = []; kept.remoteTrailers = []
        return kept
    }

    /// Only what the order of Continue watching compares.
    var asEvidence: MediaItem {
        var kept = MediaItem(id: id, type: type, userData: userData)
        kept.seriesId = seriesId; kept.indexNumber = indexNumber; kept.indexNumberEnd = indexNumberEnd
        kept.parentIndexNumber = parentIndexNumber; kept.providerIds = providerIds
        return kept
    }
}
