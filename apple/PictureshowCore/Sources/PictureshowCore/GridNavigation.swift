// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum GridVerticalMove: Equatable, Sendable {
    case card(Int), hold, stay, above, pageRetry
}

/// CAT-19: vertical navigation preserves the column, with a bounded hold for a page in flight.
public enum GridNavigation {
    public static let holdCapMillis: Int64 = 1_500
    public static let unboundedTitleFontScale: Float = 1.15
    public static func verticalMove(index: Int, columns: Int, count: Int, down: Bool, loadingMore: Bool, pageFailed: Bool = false) -> GridVerticalMove {
        guard columns > 0, index >= 0, index < count else { return .stay }
        if !down { return index >= columns ? .card(index - columns) : .above }
        let last = count - 1
        // Subtraction also avoids overflow when a malformed caller supplies a very large column count.
        if columns <= last - index { return .card(index + columns) }
        if loadingMore { return .hold }
        if last / columns > index / columns { return .card(last) }
        return pageFailed ? .pageRetry : .stay
    }
    public static func holdRelease(index: Int, columns: Int, count: Int, pageFailed: Bool = false) -> GridVerticalMove {
        verticalMove(index: index, columns: columns, count: count, down: true, loadingMore: false, pageFailed: pageFailed)
    }
    public static var sorts: [(String, String)] {
        [
            // For translators: a way to sort a library: by name.
            ("SortName", tr("Name")),
            ("DateCreated", tr("Date added")),
            ("PremiereDate", tr("Release date")),
            ("DatePlayed", tr("Date played")),
            ("CommunityRating", tr("Community rating")),
            ("CriticRating", tr("Critic rating")),
            ("OfficialRating", tr("Parental rating")),
            // For translators: a way to sort a library: by length.
            ("Runtime", tr("Runtime")),
            ("PlayCount", tr("Play count")),
            // For translators: a way to sort a library: in no order.
            ("Random", tr("Random"))
        ]
    }
    public static func sortHasDirection(_ field: String) -> Bool { field != "Random" }
    public static func defaultSortDescending(_ field: String) -> Bool {
        ["DateCreated", "PremiereDate", "DatePlayed", "CommunityRating", "CriticRating", "Runtime", "PlayCount"].contains(field)
    }
    public static func positionLabel(focusedIndex: Int, total: Int) -> String? {
        guard focusedIndex >= 0, total > 0 else { return nil }
        return "\(min(focusedIndex, total - 1) + 1) / \(total)"
    }
    public static func stripDetail(sortBy: String, descending: Bool) -> String {
        let current = sorts
        let (field, title) = current.first { $0.0 == sortBy } ?? current[0]
        if !sortHasDirection(field) { return title }
        return descending ? tr("{sort}, descending", ["sort": title]) : tr("{sort}, ascending", ["sort": title])
    }
    public static func fixedHeadCollapses(fontScale: Float, contentFocused: Bool, assistiveServiceInUse: Bool) -> Bool {
        contentFocused && !assistiveServiceInUse && fontScale > unboundedTitleFontScale
    }
    public static func fixedHeadInList(fontScale: Float, assistiveServiceInUse: Bool) -> Bool {
        assistiveServiceInUse && fontScale > unboundedTitleFontScale
    }
}

public enum ServerLabels {
    static func isMachineName(_ name: String) -> Bool {
        let pattern = #"^(?:[0-9a-f]{12}|[0-9a-f]{32}|[0-9a-f]{64}|[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12})$"#
        return name.lowercased().range(of: pattern, options: .regularExpression) != nil
    }
    public static func label(_ server: Server, all: [Server]) -> String {
        let name = server.name.trimmingCharacters(in: .whitespacesAndNewlines)
        if name.isEmpty || isMachineName(name) { return server.url.absoluteString }
        var seen = Set<String>()
        let repeats = all.filter { seen.insert("\($0.id)\u{0}\($0.url.absoluteString)").inserted }
            .filter { $0.name.trimmingCharacters(in: .whitespacesAndNewlines).caseInsensitiveCompare(name) == .orderedSame }.count > 1
        return repeats ? "\(name) · \(server.url.absoluteString)" : name
    }
    /// The same as people write it: an address without its https://.
    public static func spoken(_ server: Server, all: [Server]) -> String {
        label(server, all: all).replacingOccurrences(of: "https://", with: "").replacingOccurrences(of: "http://", with: "")
    }
}

/// PLAY-15/16: a displayed countdown follows playback rate and a suspended card, rather than a second clock.
public enum NextEpisodeCard {
    public static func seconds(wallSeconds: Int64, creditsCountdown: Bool, mediaLeftMs: Int64, speed: Double, autoPlay: Bool, ended: Bool, suspended: Bool) -> Int64? {
        guard autoPlay, !suspended || ended else { return nil }
        guard mediaLeftMs > 0, speed > 0 else { return wallSeconds }
        let value = ceil(Double(mediaLeftMs) / speed / 1_000)
        let toEnd = value >= Double(Int64.max) ? Int64.max : value.isNaN ? 0 : Int64(value)
        return creditsCountdown ? min(wallSeconds, toEnd) : toEnd
    }
}
