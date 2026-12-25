// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct HomePin: Codable, Equatable, Sendable {
    public var kind: String
    public var value: String
    public var key: String { "pin:\(kind):\(value)" }
    public init(kind: String, value: String = "") { self.kind = kind; self.value = value }
    enum CodingKeys: String, CodingKey { case kind, value }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        kind = try c.decode(String.self, forKey: .kind); value = try c.decodeIfPresent(String.self, forKey: .value) ?? ""
    }
}
public struct LibraryDisplay: Codable, Equatable, Sendable {
    public var sortBy = "SortName"
    public var descending = false
    public var list = false
    /// Wide pictures instead of posters; a list ignores it.
    public var wide = false
    public var size = PosterSize.medium
    /// How large a library draws its pictures.
    public enum PosterSize: String, Codable, CaseIterable, Sendable {
        case small = "Small", medium = "Medium", large = "Large"
        /// How much narrower or wider than usual a card is, which decides how many fit across.
        public var scale: Double { switch self { case .small: 0.74; case .medium: 1; case .large: 1.45 } }
    }
    public init() {}
    enum CodingKeys: String, CodingKey { case sortBy, descending, list, wide, size }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        sortBy = try c.decodeIfPresent(String.self, forKey: .sortBy) ?? "SortName"
        descending = try c.decodeIfPresent(Bool.self, forKey: .descending) ?? false
        list = try c.decodeIfPresent(Bool.self, forKey: .list) ?? false
        wide = try c.decodeIfPresent(Bool.self, forKey: .wide) ?? false
        size = (try? c.decodeIfPresent(PosterSize.self, forKey: .size)) ?? .medium
    }
}
public struct HomePreferences: Codable, Equatable, Sendable {
    public var order: [String] = []
    public var optionalRows = Set<String>()
    public var hidden: [String] = []
    public var pins: [HomePin] = []
    public var mergeWatching = true
    public var hiddenSeries: [String] = []
    public var landing = "home"
    public var libraries: [String: LibraryDisplay] = [:]
    /// SET-29: which episodes Next up offers.
    public var nextUp = NextUpRule()
    /// HOME-32: shows taken out of Continue watching, by series id, with the date each had last been watched by then.
    public var putAway: [String: String] = [:]
    public init(mergeWatching: Bool = true) { self.mergeWatching = mergeWatching }
    enum CodingKeys: String, CodingKey { case order, optionalRows, hidden, pins, mergeWatching, hiddenSeries, landing, libraries, nextUp, putAway }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        order = try c.decodeIfPresent([String].self, forKey: .order) ?? []
        optionalRows = try c.decodeIfPresent(Set<String>.self, forKey: .optionalRows) ?? []
        hidden = try c.decodeIfPresent([String].self, forKey: .hidden) ?? []
        pins = try c.decodeIfPresent([HomePin].self, forKey: .pins) ?? []
        mergeWatching = try c.decodeIfPresent(Bool.self, forKey: .mergeWatching) ?? true
        hiddenSeries = try c.decodeIfPresent([String].self, forKey: .hiddenSeries) ?? []
        landing = try c.decodeIfPresent(String.self, forKey: .landing) ?? "home"
        libraries = try c.decodeIfPresent([String: LibraryDisplay].self, forKey: .libraries) ?? [:]
        nextUp = try c.decodeIfPresent(NextUpRule.self, forKey: .nextUp) ?? .init()
        putAway = try c.decodeIfPresent([String: String].self, forKey: .putAway) ?? [:]
    }
}

extension Catalog {
    public static func customizedHome(rows: [HomeRow], preferences p: HomePreferences, evidence: HomeWatchingEvidence = .init()) -> [HomeRow] {
        let resume = (rows.first { $0.id == "resume" }?.items ?? []).filter { !$0.isPutAway(p, evidence) }
        let next = (rows.first { $0.id == "nextup" }?.items ?? []).filter { !p.hiddenSeries.contains($0.seriesId ?? "") && !$0.isPutAway(p, evidence) }
        var prepared: [HomeRow]
        if p.mergeWatching {
            prepared = [mergedWatching(resume: resume, next: next, evidence: evidence)] + rows.filter { !["resume", "nextup"].contains($0.id) }
        } else {
            prepared = rows.map { row in
                guard let items = ["resume": resume, "nextup": next][row.id] else { return row }
                return HomeRow(id: row.id, title: row.title, items: items, library: row.library, wide: row.wide, captions: row.captions, libraryNames: row.libraryNames)
            }
        }
        return prepared.enumerated().filter { p.isHomeRowVisible($0.element.id) && !$0.element.items.isEmpty }.sorted {
            let a = homeRowSlot($0.element.id, p.order), b = homeRowSlot($1.element.id, p.order)
            return a == b ? $0.offset < $1.offset : (a.0, a.1) < (b.0, b.1)
        }.map(\.element)
    }
    /// Only expose the settled prefix of the viewer's saved layout. Empty answered shelves do not block it.
    public static func homeRowsSoFar(rows: [HomeRow], pending: Set<String>, preferences: HomePreferences,
                                     evidence: HomeWatchingEvidence = .init()) -> [HomeRow] {
        let shown = customizedHome(rows: rows.filter { !pending.contains($0.id) }, preferences: preferences, evidence: evidence)
        guard !pending.isEmpty else { return shown }
        func displayedKey(_ id: String) -> String {
            preferences.mergeWatching && ["resume", "nextup"].contains(id) ? "watching" : id
        }
        var sourceOrder = preferences.mergeWatching ? ["watching"] : []
        for row in rows {
            let key = displayedKey(row.id)
            if !sourceOrder.contains(key) { sourceOrder.append(key) }
        }
        func position(_ id: String) -> (Int, Int, Int) {
            let slot = homeRowSlot(id, preferences.order)
            return (slot.0, slot.1, sourceOrder.firstIndex(of: id) ?? Int.max)
        }
        let waiting = pending.map(displayedKey).filter { preferences.isHomeRowVisible($0) }
        guard let first = waiting.map(position).min(by: { $0 < $1 }) else { return shown }
        return shown.filter { position($0.id) < first }
    }

    /// A layout saved in one watching mode lacks the other mode's rows: they take the place of their counterpart
    /// (resume then nextup where "watching" was; "watching" where the first of them was), not the end (HOME-12).
    static func homeRowSlot(_ key: String, _ order: [String]) -> (Int, Int) {
        var saved: [String] = []
        for k in order where !saved.contains(k) { saved.append(k) }
        func at(_ k: String) -> Int? { saved.firstIndex(of: k) }
        if let i = at(key) { return (i, 0) }
        switch key {
        case "resume": if let w = at("watching") { return (w, 0) }
        case "nextup": if let w = at("watching") { return (w, 1) }
        case "watching": if let first = [at("resume"), at("nextup")].compactMap({ $0 }).min() { return (first, 0) }
        default: break
        }
        return (Int.max, 0)
    }
    public static func homeDuplicateIds(rows: [HomeRow]) -> Set<String> {
        func key(_ value: String?) -> String { (value ?? "").split(whereSeparator: { $0.isWhitespace }).joined(separator: " ").lowercased() }
        var seen = Set<String>()
        let items = rows.filter { !$0.library }.flatMap(\.items).filter { seen.insert($0.id).inserted }
        let episodes = Dictionary(grouping: items.filter { $0.type == "Episode" && $0.seriesId != nil && !key($0.seriesName).isEmpty }, by: { key($0.seriesName) })
        let titles = Dictionary(grouping: items.filter { $0.type != "Episode" && !key($0.name).isEmpty }, by: { "\($0.type)|\(key($0.name))|\($0.productionYear.map(String.init) ?? "")" })
        return Set(episodes.values.filter { Set($0.compactMap(\.seriesId)).count > 1 }.flatMap { $0 }.map(\.id) + titles.values.filter { $0.count > 1 }.flatMap { $0 }.map(\.id))
    }
    public static func homeCardSubtitle(item: MediaItem, caption: String?, library: String?) -> String? {
        let parts = item.type == "Episode" ? [caption ?? item.episodeMarker, item.seriesName?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty, library] : [caption, library]
        return parts.compactMap { $0 }.joined(separator: " · ").nilIfEmpty
    }
    public static func detailPlayItem(item: MediaItem?, nextUp: [MediaItem], episodes: [MediaItem]) -> MediaItem? {
        let available = episodes.filter { !$0.isMissing }
        switch item?.type {
        case "Series": return nextUp.first { !$0.isMissing } ?? available.first { !$0.userData.played } ?? available.first
        case "Season": return seasonPlayItem(nextUp: nextUp, available: available)
        case "Movie", "Episode", "Video", "MusicVideo": return item.flatMap { $0.isMissing ? nil : $0 }
        default: return nil
        }
    }
    /// CAT-06b: where the viewer is in a season: the episode their show's Play names when it is in this one, else the one they
    /// started and watched last, else the first not watched, else the first.
    private static func seasonPlayItem(nextUp: [MediaItem], available: [MediaItem]) -> MediaItem? {
        let next = nextUp.first { !$0.isMissing }?.id
        var started: MediaItem?
        for episode in available where episode.isResumable && !episode.userData.played {
            if let best = started, (best.userData.lastPlayedDate ?? "") >= (episode.userData.lastPlayedDate ?? "") { continue }
            started = episode
        }
        return available.first { $0.id == next } ?? started ?? available.first { !$0.userData.played } ?? available.first
    }
    public static func missingItemLabel(item: MediaItem, today: String) -> String? {
        guard item.isMissing else { return nil }
        let date = String((item.premiereDate ?? "").prefix(10)), parts = date.split(separator: "-")
        guard date.range(of: #"^\d{4}-\d{2}-\d{2}$"#, options: .regularExpression) != nil, parts.count == 3,
              let year = Int(parts[0]), let month = Int(parts[1]), (1...12).contains(month),
              let day = Int(parts[2]), (1...31).contains(day) else { return tr("Not in your library") }
        let shown = shortDate(year: year, month: month, day: day, fallback: date)
        let airs = date > today ? tr("Airs {date}", ["date": shown]) : tr("Aired {date}", ["date": shown])
        return tr("Not in your library") + " · " + airs
    }

    private static func shortDate(year: Int, month: Int, day: Int, fallback: String) -> String {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(secondsFromGMT: 0)!
        var components = DateComponents()
        components.year = year; components.month = month; components.day = day
        guard let value = calendar.date(from: components),
              calendar.component(.year, from: value) == year,
              calendar.component(.month, from: value) == month,
              calendar.component(.day, from: value) == day else { return fallback }
        let formatter = DateFormatter()
        formatter.calendar = calendar
        formatter.timeZone = calendar.timeZone
        let locale = Words.locale
        formatter.locale = locale
        let pattern = locale.language.languageCode?.identifier == Words.english
            ? "MMM d, yyyy"
            : (DateFormatter.dateFormat(fromTemplate: "yMMMd", options: 0, locale: locale) ?? "MMM d, yyyy")
        formatter.dateFormat = pattern
        return Words.given(formatter.string(from: value))
    }
    public static func homePreferencesDocument(before: [String: JSONValue], preferences: HomePreferences) throws -> [String: JSONValue] {
        var result = before, custom: [String: JSONValue] = [:]
        if case .object(let value) = before["CustomPrefs"] { custom = value }
        // HOME-32: beside the layout, not in it. An app that doesn't know these shows writes the whole layout back without
        // them, and leaves a key it doesn't know alone.
        if !preferences.putAway.isEmpty || custom[putAwayKey] != nil {
            custom[putAwayKey] = .string(String(decoding: try JSONEncoder().encode(preferences.putAway), as: UTF8.self))
        }
        // Preserve layout fields from newer clients when updating the fields this version knows.
        let encoder = JSONEncoder()
        var layout = custom["pictureshow.home.v1"]?.string.flatMap { try? JSONDecoder().decode([String: JSONValue].self, from: Data($0.utf8)) } ?? [:]
        var changed = try JSONDecoder().decode([String: JSONValue].self, from: encoder.encode(preferences))
        changed["putAway"] = nil
        // A library's own entry holds choices this version doesn't know either, such as how large it draws its posters. An
        // entry that is gone was taken away (a playlist back in its own order) and stays gone.
        if case .object(let old) = layout["libraries"], case .object(let new) = changed["libraries"] {
            changed["libraries"] = .object(new.reduce(into: [:]) { kept, entry in
                guard case .object(let before) = old[entry.key], case .object(let after) = entry.value else { kept[entry.key] = entry.value; return }
                kept[entry.key] = .object(before.merging(after) { $1 })
            })
        }
        layout["putAway"] = nil
        layout.merge(changed) { _, new in new }
        custom["pictureshow.home.v1"] = .string(String(decoding: try encoder.encode(layout), as: UTF8.self))
        result["CustomPrefs"] = .object(custom); result["Client"] = .string("pictureshow")
        return result
    }
    public static func readHomePreferences(document: [String: JSONValue]) -> HomePreferences? {
        guard case .object(let custom) = document["CustomPrefs"], let raw = custom["pictureshow.home.v1"]?.string else { return nil }
        guard var home = try? JSONDecoder().decode(HomePreferences.self, from: Data(raw.utf8)) else { return nil }
        // An unreadable list only brings shows back; it doesn't cost the viewer their layout.
        if let shows = custom[putAwayKey]?.string.flatMap({ try? JSONDecoder().decode([String: String].self, from: Data($0.utf8)) }) { home.putAway = shows }
        return home
    }
    private static let putAwayKey = "pictureshow.putAway.v1"
    public static func editableHomeKeys(keys: [String], preferences p: HomePreferences) -> [String] {
        let inactive = p.mergeWatching ? ["resume", "nextup"] : ["watching"]
        var seen = Set<String>()
        // The same slots Home sorts by (HOME-03), so the editor lists rows where Home shows them after Combine changes.
        return keys.filter { !inactive.contains($0) && seen.insert($0).inserted }.enumerated().sorted {
            let a = homeRowSlot($0.element, p.order), b = homeRowSlot($1.element, p.order)
            return a == b ? $0.offset < $1.offset : (a.0, a.1) < (b.0, b.1)
        }.map(\.element)
    }
    public static func moveHomeRow(order: [String], visible: [String], key: String, delta: Int) -> [String] {
        var seen = Set<String>(), active = visible.filter { seen.insert($0).inserted }
        guard let from = active.firstIndex(of: key), !active.isEmpty else { return order }
        let to = max(0, min(active.count - 1, from + delta))
        guard from != to else { return order }
        active.insert(active.remove(at: from), at: to)
        seen = []; var index = 0
        return (order + visible).filter { seen.insert($0).inserted }.map { value in
            guard visible.contains(value) else { return value }; defer { index += 1 }; return active[index]
        }
    }
}

public struct HomeNotice: Equatable, Sendable {
    public enum Kind: String, Sendable { case none = "None", showingEarlier = "ShowingEarlier", downloadsFirst = "DownloadsFirst", error = "Error" }
    public var kind: Kind
    public var text: String?
    public var watchDownloads: Bool
    public var retry: Bool { kind != .none }

    public init(unreachable: Bool, error: String?, hasContent: Bool, hasDownloads: Bool, serverName: String?,
                reach: ServerReach? = nil, device: String = ConversionNotice.defaultDevice) {
        watchDownloads = unreachable && hasDownloads
        if unreachable && hasContent {
            kind = .showingEarlier
            text = sentences([(reach ?? .unreachable).lead(device: device, serverName: serverName), tr("Showing what was loaded earlier.")])
        } else if watchDownloads {
            kind = .downloadsFirst
            if let reach, reach != .unreachable {
                text = sentences([reach.lead(device: device, serverName: serverName), tr("Your downloads still play.")])
            } else {
                text = tr("Could not reach the server. Your downloads still play.")
            }
        } else if unreachable, let reach {
            kind = .error
            text = reach.lead(device: device, serverName: serverName)
        } else {
            kind = error == nil ? .none : .error
            text = error
        }
    }
}

extension Server {
    /// A viewer choosing between accounts needs a host only when the saved names would be ambiguous.
    public func displayName(among servers: [Server]) -> String? {
        let title = name.trimmingCharacters(in: .whitespacesAndNewlines)
        let named = !title.isEmpty && !ServerLabels.isMachineName(title)
        var seen = Set<String>()
        let others = servers.filter { $0.id != id && seen.insert($0.id).inserted }
        if named && !others.contains(where: { $0.name.trimmingCharacters(in: .whitespacesAndNewlines).caseInsensitiveCompare(title) == .orderedSame }) { return title }
        if !named && others.isEmpty { return nil }
        func short(_ host: String) -> String {
            if host.contains(":") || host.split(separator: ".").allSatisfy({ $0.allSatisfy(\.isNumber) }) { return host }
            return host.components(separatedBy: ".").first ?? host
        }
        let host = url.host ?? url.absoluteString
        let label = short(host)
        let collision = others.contains { short($0.url.host ?? "").caseInsensitiveCompare(label) == .orderedSame }
        let address = collision ? host : label
        let display = address.contains(":") && !address.hasPrefix("[") ? "[\(address)]" : address
        return named ? title + " · " + display : display
    }
}

extension Catalog {
    public static func offersRestoreAllSeries(hidden: [String], available: [String]) -> Bool {
        let removed = Set(hidden)
        return removed.count > 1 || !removed.isSubset(of: available)
    }
}
