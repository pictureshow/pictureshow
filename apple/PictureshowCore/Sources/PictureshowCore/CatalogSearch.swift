// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct CatalogSearchResult: Sendable {
    public let query: String
    public fileprivate(set) var rows: [SearchKind: [MediaItem]] = [:]
    public fileprivate(set) var showingFor: String?
    fileprivate var lastError: String?
    public var failed: String? { rows.isEmpty ? lastError : nil }
    public var isEmpty: Bool { rows.values.allSatisfy(\.isEmpty) }
    public var recentQuery: String { showingFor ?? query }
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
    public func catalogSearch(account: Account, query: String) async throws -> CatalogSearchResult {
        let term = CatalogRules.normalizedSearch(query)
        guard term.count >= 2 else { return CatalogSearchResult(query: term) }
        var original = await searchAll(account: account, query: term)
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

    private func searchAll(account: Account, query: String) async -> CatalogSearchResult {
        await withTaskGroup(of: (SearchKind, Result<[MediaItem], Error>).self) { group in
            for kind in SearchKind.allCases {
                group.addTask {
                    do { return (kind, .success(try await self.search(account: account, query: query, kind: kind).items)) }
                    catch { return (kind, .failure(error)) }
                }
            }
            var found = CatalogSearchResult(query: query)
            for await (kind, result) in group {
                switch result {
                case .success(let items): found.rows[kind] = items
                case .failure(let error): found.lastError = error.localizedDescription
                }
            }
            return found
        }
    }
}
