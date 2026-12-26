// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// What a library grid asks the server for: which items, in what order, narrowed by which filters.
public struct LibraryQuery: Equatable, Sendable {
    public enum Sort: String, CaseIterable, Sendable {
        case name = "SortName", dateAdded = "DateCreated", releaseDate = "PremiereDate", rating = "CommunityRating", runtime = "Runtime", random = "Random"
        public var title: String {
            switch self {
            // For translators: a way to sort a library: by name.
            case .name: return tr("Name")
            case .dateAdded: return tr("Date added")
            case .releaseDate: return tr("Release date")
            case .rating: return tr("Rating")
            // For translators: a way to sort a library: by length.
            case .runtime: return tr("Runtime")
            // For translators: a way to sort a library: in no order.
            case .random: return tr("Random")
            }
        }
        /// The direction a viewer expects when first choosing this sort.
        public var defaultDescending: Bool { self != .name && self != .random }
    }

    public var parentID: String
    public var collectionType: String?
    public var sort: Sort = .name
    public var descending = false
    public var facets = LibraryFilters()
    /// The page is one kind of a collection's titles (BROWSE-12).
    public var types: [String]?

    public init(parentID: String, collectionType: String?) {
        self.parentID = parentID; self.collectionType = collectionType
    }

    /// Movie and show libraries list their titles recursively, so folders on disk don't leak into the grid.
    /// Anything else browses its direct children.
    public var itemTypes: String? {
        if let types { return types.joined(separator: ",") }
        switch collectionType {
        case "musicvideos": return "MusicVideo"
        case "homevideos": return "Video,Photo"
        default: return Catalog.libraryBrowseScope(collectionType).includeItemTypes
        }
    }

    public func queryItems(startIndex: Int, limit: Int, fields: String) -> [URLQueryItem] {
        let sortBy = sort == .name ? "SortName" : "\(sort.rawValue),SortName"
        var items = [
            URLQueryItem(name: "parentId", value: parentID),
            URLQueryItem(name: "sortBy", value: sortBy),
            URLQueryItem(name: "sortOrder", value: descending ? "Descending" : "Ascending"),
            URLQueryItem(name: "startIndex", value: String(max(0, startIndex))),
            URLQueryItem(name: "limit", value: String(min(200, max(1, limit)))),
            URLQueryItem(name: "enableTotalRecordCount", value: "true"),
            URLQueryItem(name: "fields", value: fields),
        ]
        if let itemTypes {
            items.append(URLQueryItem(name: "recursive", value: types == nil ? "true" : "false"))
            items.append(URLQueryItem(name: "includeItemTypes", value: itemTypes))
        }
        return items + facets.query(shows: collectionType == "tvshows")
    }
}

extension JellyfinClient {
    public func libraryQueue(account: Account, library: MediaItem, query: LibraryQuery, shuffle: Bool) async throws -> [MediaItem] {
        guard let scope = Catalog.collectionPlayScope(type: library.type, collectionType: library.collectionType) else { return [] }
        var sort = query
        if !scope.filtered { sort.facets = .init() }
        if shuffle { sort.sort = .random }
        var params = sort.queryItems(startIndex: 0, limit: 1, fields: "UserData,MediaSources,PrimaryImageAspectRatio")
            .filter { !["limit", "includeItemTypes", "recursive"].contains($0.name) }
        params += [URLQueryItem(name: "includeItemTypes", value: scope.includeItemTypes),
                   URLQueryItem(name: "limit", value: String(Catalog.queueLimit)),
                   URLQueryItem(name: "recursive", value: String(scope.recursive))]
        let data = try await request(account: account, path: "Items", query: params)
        let titles = try JSONDecoder().decode(ItemPage.self, from: data).items
        return Array(titles.filter { !$0.isMissing && ["Movie", "Episode", "Video"].contains($0.type) }.prefix(Catalog.queueLimit))
    }

    /// BROWSE-13: one title at random that fits the filters. Unless they say something about watched, one nobody here has seen, if there is any.
    public func surprise(account: Account, query: LibraryQuery) async throws -> MediaItem? {
        var ask = query
        ask.sort = .random; ask.descending = false
        if ask.facets.unwatched == nil, ask.facets.watched == nil, ask.facets.inProgress == nil {
            var unseen = ask
            unseen.facets.unwatched = true
            if let item = try await libraryPage(account: account, query: unseen, limit: 1).items.first { return item }
        }
        return try await libraryPage(account: account, query: ask, limit: 1).items.first
    }

    public func people(account: Account, library: String, term: String) async throws -> [MediaItem] {
        let data = try await request(account: account, path: "Persons", query: [
            URLQueryItem(name: "parentId", value: library), URLQueryItem(name: "searchTerm", value: term),
            URLQueryItem(name: "limit", value: "40")])
        return try JSONDecoder().decode(ItemPage.self, from: data).items
    }
}
