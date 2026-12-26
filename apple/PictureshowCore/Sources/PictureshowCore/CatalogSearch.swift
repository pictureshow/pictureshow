// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct CatalogSearchResult: Sendable {
    public let query: String
    public fileprivate(set) var rows: [SearchKind: [MediaItem]] = [:]
    public fileprivate(set) var showingFor: String?
    fileprivate var lastError: String?
    /// Nothing was found and part of it was never answered: that isn't "No results".
    public var failed: String? { isEmpty ? lastError : nil }
    public var isEmpty: Bool { rows.values.allSatisfy(\.isEmpty) }
    public var recentQuery: String { showingFor ?? query }
    /// With what `old` had found of the kinds that haven't answered yet.
    public func over(_ old: CatalogSearchResult?) -> CatalogSearchResult {
        var both = self
        both.rows.merge(old?.rows ?? [:]) { new, _ in new }
        return both
    }
    /// The kinds that found something, in the order their rows show (CAT-14b).
    public var order: [SearchKind] {
        let groups = SearchKind.allCases.compactMap { kind in rows[kind].flatMap { $0.isEmpty ? nil : (type: kind.rawValue, names: $0.map(\.name)) } }
        return SearchGroupOrder.order(query: recentQuery, groups: groups).compactMap(SearchKind.init(rawValue:))
    }
}

/// CAT-14b, as Kotlin's `searchGroupOrder`: video and people groups before music groups; within each half, a kind holding a
/// title that is the query comes first, then one holding a title that begins with it, then the rest. Episodes count one tier
/// lower, since a library holds so many that one nearly always begins with the words typed. Ties keep the fixed order.
public enum SearchGroupOrder {
    public static func order(query: String, groups: [(type: String, names: [String])]) -> [String] {
        let forms = matchForms(query)
        func bucket(_ type: String) -> Int { SearchKind(rawValue: type).map { $0.isMusic ? 1 : 0 } ?? 2 }
        func tier(_ group: (type: String, names: [String])) -> Int {
            guard !forms.isEmpty else { return 2 }
            let best = group.names.map { name -> Int in
                let titles = matchForms(name)
                if !titles.isDisjoint(with: forms) { return 0 }
                return titles.contains { title in forms.contains { title.hasPrefix($0) } } ? 1 : 2
            }.min() ?? 2
            return group.type == SearchKind.episodes.rawValue ? min(best + 1, 2) : best
        }
        func fixed(_ type: String) -> Int { SearchKind.allCases.firstIndex { $0.rawValue == type } ?? Int.max }
        var seen = Set<String>()
        return groups.filter { seen.insert($0.type).inserted }.enumerated()
            .map { (key: [bucket($0.element.type), tier($0.element), fixed($0.element.type), $0.offset], type: $0.element.type) }
            .sorted { $0.key.lexicographicallyPrecedes($1.key) }.map(\.type)
    }

    /// Lower case, punctuation as spaces, with and without a leading article.
    private static func matchForms(_ text: String) -> Set<String> {
        let kept = String(String.UnicodeScalarView(text.lowercased().unicodeScalars.map { scalar in
            switch scalar.properties.generalCategory {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter, .decimalNumber: return scalar
            default: return " "
            }
        }))
        let plain = kept.split(separator: " ").joined(separator: " ")
        guard !plain.isEmpty else { return [] }
        let article = ["the ", "a ", "an "].first { plain.hasPrefix($0) && plain.count > $0.count }
        return Set([plain] + (article.map { [String(plain.dropFirst($0.count))] } ?? []))
    }
}

actor SearchTitleCache {
    private struct Viewer: Hashable {
        let server: URL
        let user: String
    }

    private var reads: [Viewer: Task<[String], Error>] = [:]

    func titles(for account: Account, load: @escaping @Sendable () async throws -> [String]) async throws -> [String] {
        let key = Viewer(server: account.server.url, user: account.userId)
        if let read = reads[key] { return try await read.value }
        let read = Task {
            do { return try await load() }
            catch { reads[key] = nil; throw error }
        }
        reads[key] = read
        return try await read.value
    }
}

extension JellyfinClient {
    /// `soFar` hears of every kind that has answered while others are still on their way.
    public func catalogSearch(account: Account, query: String, soFar: (@Sendable (CatalogSearchResult) async -> Void)? = nil) async throws -> CatalogSearchResult {
        let term = CatalogRules.normalizedSearch(query)
        guard term.count >= 2 else { return CatalogSearchResult(query: term) }
        var original = await searchAll(account: account, query: term, soFar: soFar)
        try Task.checkCancellation()
        guard original.lastError == nil, original.isEmpty else { return original }
        let titles = try? await searchTitleCache.titles(for: account) {
            let query = [URLQueryItem(name: "includeItemTypes", value: "Movie,Series,BoxSet"),
                         URLQueryItem(name: "recursive", value: "true"), URLQueryItem(name: "sortBy", value: "SortName"),
                         URLQueryItem(name: "sortOrder", value: "Ascending"), URLQueryItem(name: "enableImages", value: "false"),
                         URLQueryItem(name: "enableUserData", value: "false"), URLQueryItem(name: "limit", value: "10000")]
            let data = try await self.request(account: account, path: "Items", query: query)
            struct Names: Decodable {
                struct Item: Decodable { let Name: String? }
                let Items: [Item]
            }
            return try JSONDecoder().decode(Names.self, from: data).Items.compactMap(\.Name)
        }
        try Task.checkCancellation()
        guard let titles, let meant = CatalogRules.correctedSearch(query: term, titles: titles) else { return original }
        try Task.checkCancellation()
        let corrected = await searchAll(account: account, query: meant)
        try Task.checkCancellation()
        if !corrected.isEmpty {
            original.showingFor = meant
            original.rows = corrected.rows
            original.lastError = corrected.lastError
        }
        return original
    }

    /// Three at a time: a busy server answers nine at once much later than it answers the first, and a word typed on asks again.
    private func searchAll(account: Account, query: String, soFar: (@Sendable (CatalogSearchResult) async -> Void)? = nil) async -> CatalogSearchResult {
        await withTaskGroup(of: (SearchKind, Result<[MediaItem], Error>).self) { group in
            var waiting = SearchKind.allCases[...]
            func next() {
                guard let kind = waiting.popFirst(), !Task.isCancelled else { return }
                group.addTask {
                    do { return (kind, .success(try await self.search(account: account, query: query, kind: kind).items)) }
                    catch where !Task.isCancelled {
                        // A connection that broke meanwhile, as after a film: a second try opens a new one.
                        try? await Task.sleep(for: .milliseconds(400))
                        do { return (kind, .success(try await self.search(account: account, query: query, kind: kind).items)) }
                        catch { return (kind, .failure(error)) }
                    } catch { return (kind, .failure(error)) }
                }
            }
            var found = CatalogSearchResult(query: query)
            for _ in 0..<3 { next() }
            for await (kind, result) in group {
                next()
                switch result {
                case .success(let items): found.rows[kind] = items
                case .failure(let error): found.lastError = error.localizedDescription
                }
                if let soFar, !Task.isCancelled, found.rows.count < SearchKind.allCases.count { await soFar(found) }
            }
            return found
        }
    }
}
