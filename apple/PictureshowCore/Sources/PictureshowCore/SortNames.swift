// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct LibraryFilters: Equatable, Codable, Sendable {
    public enum Resolution: String, Codable, Sendable {
        case any = "ANY", sd = "SD", hd = "HD", fullHD = "FULL_HD", uhd = "UHD"
        var bounds: (Int?, Int?) {
            switch self {
            case .any: return (nil, nil)
            case .sd: return (nil, 719)
            case .hd: return (720, 1919)
            case .fullHD: return (1920, 3839)
            case .uhd: return (3840, nil)
            }
        }
    }
    public var genre, officialRating, personId, personName, studio: String?
    public var year: Int?
    public var unwatched, favorite: Bool?
    public var resolution: Resolution?
    public init() {}

    var query: [URLQueryItem] {
        let (min, max) = (resolution ?? .any).bounds
        return [URLQueryItem(name: "genres", value: genre),
                URLQueryItem(name: "years", value: year.map(String.init)),
                URLQueryItem(name: "officialRatings", value: officialRating),
                URLQueryItem(name: "isPlayed", value: unwatched == true ? "false" : nil),
                URLQueryItem(name: "isFavorite", value: favorite == true ? "true" : nil),
                URLQueryItem(name: "minWidth", value: min.map(String.init)),
                URLQueryItem(name: "maxWidth", value: max.map(String.init)),
                URLQueryItem(name: "personIds", value: personId),
                URLQueryItem(name: "studios", value: studio)]
            .filter { $0.value?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false }
    }
}

extension JellyfinClient {
    /// Collect the letter rail in grid order without fetching images or user data.
    public func sortNames(account: Account, parentID: String, includeItemTypes: String?, recursive: Bool,
                          sortBy: String, descending: Bool, filters: LibraryFilters = .init()) async throws -> ItemPage {
        let query = [URLQueryItem(name: "parentId", value: parentID.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : parentID),
                     URLQueryItem(name: "recursive", value: String(recursive)),
                     URLQueryItem(name: "includeItemTypes", value: includeItemTypes),
                     URLQueryItem(name: "sortBy", value: sortBy),
                     URLQueryItem(name: "sortOrder", value: descending ? "Descending" : "Ascending"),
                     URLQueryItem(name: "fields", value: "SortName"),
                     URLQueryItem(name: "enableImages", value: "false"),
                     URLQueryItem(name: "enableUserData", value: "false"),
                     URLQueryItem(name: "limit", value: "10000")].filter { $0.value != nil } + filters.query
        let data = try await request(account: account, path: "Items", query: query)
        return try JSONDecoder().decode(ItemPage.self, from: data)
    }
}

extension JellyfinClient {
    public func letterIndex(account: Account, query: LibraryQuery) async throws -> [String] {
        var parameters = query.queryItems(startIndex: 0, limit: 1, fields: "SortName").filter { $0.name != "limit" }
        parameters += [URLQueryItem(name: "limit", value: "10000"),
                       URLQueryItem(name: "enableImages", value: "false"),
                       URLQueryItem(name: "enableUserData", value: "false")]
        let data = try await request(account: account, path: "Items", query: parameters)
        return try JSONDecoder().decode(ItemPage.self, from: data).items.map { $0.sortName ?? $0.name }
    }
}
