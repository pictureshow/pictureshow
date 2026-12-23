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
    public init() {}
    enum CodingKeys: String, CodingKey { case sortBy, descending, list }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        sortBy = try c.decodeIfPresent(String.self, forKey: .sortBy) ?? "SortName"
        descending = try c.decodeIfPresent(Bool.self, forKey: .descending) ?? false
        list = try c.decodeIfPresent(Bool.self, forKey: .list) ?? false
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
    public init(mergeWatching: Bool = true) { self.mergeWatching = mergeWatching }
    enum CodingKeys: String, CodingKey { case order, optionalRows, hidden, pins, mergeWatching, hiddenSeries, landing, libraries, nextUp }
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
    }
}

extension Catalog {
    public static func customizedHome(rows: [HomeRow], preferences p: HomePreferences, evidence: HomeWatchingEvidence = .init()) -> [HomeRow] {
        let resume = rows.first { $0.id == "resume" }?.items ?? []
        let next = (rows.first { $0.id == "nextup" }?.items ?? []).filter { !p.hiddenSeries.contains($0.seriesId ?? "") }
        var prepared: [HomeRow]
        if p.mergeWatching {
            prepared = [mergedWatching(resume: resume, next: next, evidence: evidence)] + rows.filter { !["resume", "nextup"].contains($0.id) }
        } else {
            prepared = rows.map { $0.id == "nextup" ? HomeRow(id: $0.id, title: $0.title, items: next, library: $0.library, wide: $0.wide, captions: $0.captions, libraryNames: $0.libraryNames) : $0 }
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
        let parts = item.type == "Episode" ? [item.seriesName?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty, library, caption ?? item.episodeMarker] : [caption, library]
        return parts.compactMap { $0 }.joined(separator: " · ").nilIfEmpty
    }
    public static func detailPlayItem(item: MediaItem?, nextUp: [MediaItem], episodes: [MediaItem]) -> MediaItem? {
        let available = episodes.filter { !$0.isMissing }
        switch item?.type {
        case "Series": return nextUp.first { !$0.isMissing } ?? available.first { !$0.userData.played } ?? available.first
        case "Season": return available.first { !$0.userData.played } ?? available.first
        case "Movie", "Episode", "Video", "MusicVideo": return item.flatMap { $0.isMissing ? nil : $0 }
        default: return nil
        }
    }
    public static func missingItemLabel(item: MediaItem, today: String) -> String? {
        guard item.isMissing else { return nil }
        let date = String((item.premiereDate ?? "").prefix(10)), parts = date.split(separator: "-")
        guard date.range(of: #"^\d{4}-\d{2}-\d{2}$"#, options: .regularExpression) != nil, parts.count == 3,
              let month = Int(parts[1]), (1...12).contains(month), let day = Int(parts[2]), (1...31).contains(day) else { return "Not in your library" }
        let months = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"]
        return "Not in your library · \(date > today ? "Airs" : "Aired") \(months[month - 1]) \(day), \(parts[0])"
    }
    public static func homePreferencesDocument(before: [String: JSONValue], preferences: HomePreferences) throws -> [String: JSONValue] {
        var result = before, custom: [String: JSONValue] = [:]
        if case .object(let value) = before["CustomPrefs"] { custom = value }
        // Preserve layout fields from newer clients when updating the fields this version knows.
        let encoder = JSONEncoder()
        var layout = custom["pictureshow.home.v1"]?.string.flatMap { try? JSONDecoder().decode([String: JSONValue].self, from: Data($0.utf8)) } ?? [:]
        var changed = try JSONDecoder().decode([String: JSONValue].self, from: encoder.encode(preferences))
        // A library's own entry holds choices this version doesn't know either, such as how large it draws its posters.
        if case .object(let old) = layout["libraries"], case .object(let new) = changed["libraries"] {
            changed["libraries"] = .object(old.merging(new) { before, after in
                guard case .object(let before) = before, case .object(let after) = after else { return after }
                return .object(before.merging(after) { $1 })
            })
        }
        layout.merge(changed) { _, new in new }
        custom["pictureshow.home.v1"] = .string(String(decoding: try encoder.encode(layout), as: UTF8.self))
        result["CustomPrefs"] = .object(custom); result["Client"] = .string("pictureshow")
        return result
    }
    public static func readHomePreferences(document: [String: JSONValue]) -> HomePreferences? {
        guard case .object(let custom) = document["CustomPrefs"], let raw = custom["pictureshow.home.v1"]?.string else { return nil }
        return try? JSONDecoder().decode(HomePreferences.self, from: Data(raw.utf8))
    }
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

    public init(unreachable: Bool, error: String?, hasContent: Bool, hasDownloads: Bool, serverName: String?) {
        watchDownloads = unreachable && hasDownloads
        if unreachable && hasContent {
            kind = .showingEarlier
            let name = (serverName ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let id = name.filter { $0 != "-" }
            let machine = id.count >= 12 && id.allSatisfy(\.isHexDigit) && id.contains(where: \.isNumber)
            let spoken = name.isEmpty ? "the server" : (machine ? "your server" : name)
            text = "Can't reach \(spoken). Showing what was loaded earlier."
        } else if watchDownloads {
            kind = .downloadsFirst
            text = "Could not reach the server. Your downloads still play."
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
