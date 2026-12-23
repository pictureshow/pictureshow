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
    public var inProgress, watched, hasSubtitles, hasTrailer, hasExtras: Bool?
    public var tag: String?
    public var audio, subtitles: FilterLanguage?
    /// Whether a show is still being made, by the server's own names.
    public enum SeriesStatus: String, Codable, Sendable { case continuing = "Continuing", ended = "Ended" }
    public var status: SeriesStatus?
    public var resolution: Resolution?
    public init() {}

    /// BROWSE-06: the query for these choices. A library of shows asks about picture quality differently: a show has no
    /// width of its own, so the server is asked whether it holds HD or 4K episodes.
    func query(shows: Bool = false) -> [URLQueryItem] {
        let picture = resolution ?? .any
        let (min, max): (Int?, Int?) = shows ? (nil, nil) : picture.bounds
        return [URLQueryItem(name: "is4K", value: shows && picture == .uhd ? "true" : nil),
                URLQueryItem(name: "isHd", value: shows && picture != .any && picture != .uhd ? String(picture != .sd) : nil),
                URLQueryItem(name: "genres", value: genre),
                URLQueryItem(name: "years", value: year.map(String.init)),
                URLQueryItem(name: "officialRatings", value: officialRating),
                URLQueryItem(name: "isPlayed", value: watched == true ? "true" : unwatched == true ? "false" : nil),
                URLQueryItem(name: "filters", value: inProgress == true ? "IsResumable" : nil),
                URLQueryItem(name: "tags", value: tag),
                URLQueryItem(name: "audioLanguages", value: audio?.codes.joined(separator: ",")),
                URLQueryItem(name: "subtitleLanguages", value: subtitles?.codes.joined(separator: ",")),
                URLQueryItem(name: "hasSubtitles", value: hasSubtitles == true ? "true" : nil),
                URLQueryItem(name: "hasTrailer", value: hasTrailer == true ? "true" : nil),
                URLQueryItem(name: "hasSpecialFeature", value: hasExtras == true ? "true" : nil),
                URLQueryItem(name: "seriesStatus", value: status?.rawValue),
                URLQueryItem(name: "isFavorite", value: favorite == true ? "true" : nil),
                URLQueryItem(name: "minWidth", value: min.map(String.init)),
                URLQueryItem(name: "maxWidth", value: max.map(String.init)),
                URLQueryItem(name: "personIds", value: personId),
                URLQueryItem(name: "studios", value: studio)]
            .filter { $0.value?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false }
    }
}

/// One language as a viewer knows it, with every code this library's files spell it by ("en" and "eng").
public struct FilterLanguage: Hashable, Codable, Sendable {
    public let name: String, codes: [String]
    public init(name: String, codes: [String]) { self.name = name; self.codes = codes }
}

/// The server's own entry for one spelling of a language: "English (eng)", "eng".
public struct LanguageFacet: Decodable, Sendable {
    public let name, value: String
    enum CodingKeys: String, CodingKey { case name = "Name", value = "Value" }
    public init(name: String, value: String) { self.name = name; self.value = value }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        value = try c.decodeIfPresent(String.self, forKey: .value) ?? ""
    }

    /// One choice per language, by name; `label` names a code, else the server's own words without the code after them.
    public static func languages(_ facets: [LanguageFacet], label: (String) -> String?) -> [FilterLanguage] {
        var order: [String] = [], codes: [String: [String]] = [:]
        for facet in facets where !facet.value.trimmingCharacters(in: .whitespaces).isEmpty {
            let plain = facet.name.range(of: " (", options: .backwards).map { String(facet.name[..<$0.lowerBound]) } ?? facet.name
            let name = label(facet.value)?.nilIfEmpty ?? plain.nilIfEmpty ?? facet.value
            if codes[name] == nil { order.append(name) }
            if codes[name]?.contains(facet.value) != true { codes[name, default: []].append(facet.value) }
        }
        return order.map { FilterLanguage(name: $0, codes: codes[$0] ?? []) }.sorted { $0.name.lowercased() < $1.name.lowercased() }
    }
}

extension JellyfinClient {
    /// The languages of a library's sound and subtitles. A server that can't say answers with none.
    public func filterLanguages(account: Account, parentID: String, collectionType: String?) async -> (audio: [LanguageFacet], subtitles: [LanguageFacet]) {
        struct Answer: Decodable { let AudioLanguages, SubtitleLanguages: [LanguageFacet]? }
        let types = ["movies": "Movie", "tvshows": "Series"][collectionType ?? ""]
        let query = [URLQueryItem(name: "parentId", value: parentID), URLQueryItem(name: "recursive", value: "true"),
                     URLQueryItem(name: "includeItemTypes", value: types)].filter { $0.value != nil }
        guard let data = try? await request(account: account, path: "Items/Filters2", query: query),
              let answer = try? JSONDecoder().decode(Answer.self, from: data) else { return ([], []) }
        return (answer.AudioLanguages ?? [], answer.SubtitleLanguages ?? [])
    }

    public func studios(account: Account, library: String, term: String) async throws -> [MediaItem] {
        try await page(account: account, path: "Studios", query: [URLQueryItem(name: "parentId", value: library),
            URLQueryItem(name: "searchTerm", value: term.nilIfEmpty), URLQueryItem(name: "limit", value: "60"),
            URLQueryItem(name: "recursive", value: "true"), URLQueryItem(name: "sortBy", value: "SortName")].filter { $0.value != nil }).items
    }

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
                     URLQueryItem(name: "limit", value: "10000")].filter { $0.value != nil } + filters.query()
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
