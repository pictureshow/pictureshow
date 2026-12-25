// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum MusicSort: String, Sendable {
    case title = "TITLE", artist = "ARTIST", released = "RELEASED", added = "ADDED", played = "PLAYED", mostPlayed = "MOST_PLAYED"

    public var label: String {
        switch self {
        // For translators: an order for a list, by name.
        case .title: return tr("A to Z")
        // For translators: an order for a list, by the artist's name.
        case .artist: return tr("Artist")
        // For translators: an order for a list of albums, newest first.
        case .released: return tr("Newest release")
        case .added: return tr("Recently added")
        case .played: return tr("Recently played")
        case .mostPlayed: return tr("Most played")
        }
    }

    fileprivate func fields(for section: MusicSection) -> String {
        // A song's SortName starts with disc and track numbers.
        let name = section == .songs ? "Name" : "SortName"
        switch self {
        case .title: return name
        case .artist: return section == .songs ? "AlbumArtist,Album,ParentIndexNumber,IndexNumber,SortName" : "AlbumArtist,SortName"
        case .released: return "PremiereDate,ProductionYear," + name
        case .added: return "DateCreated," + name
        case .played: return "DatePlayed," + name
        case .mostPlayed: return "PlayCount," + name
        }
    }
}

extension MusicSection {
    public var sorts: [MusicSort] {
        switch self {
        case .albums: return [.title, .artist, .released, .added]
        case .songs: return [.title, .artist, .added, .played, .mostPlayed]
        case .artists, .albumArtists, .playlists: return [.title, .added]
        default: return [.title]
        }
    }

    public func hasLetters(sort: MusicSort) -> Bool {
        sort == .title && [.albums, .artists, .albumArtists].contains(self)
    }
}

public struct MusicFilter: Equatable, Sendable {
    public var favorites: Bool
    public var genreID, genre: String?
    public var decade: Int?
    public var count: Int { [favorites, genreID != nil, decade != nil].filter { $0 }.count }

    public init(favorites: Bool = false, genreID: String? = nil, genre: String? = nil, decade: Int? = nil) {
        self.favorites = favorites
        self.genreID = genreID
        self.genre = genre
        self.decade = decade
    }
}

extension MusicCatalog {
    public enum Shelf: String, Sendable {
        case added = "recently-added", played = "recently-played", released = "recently-released"
    }

    public static func landing(_ shelf: Shelf, library: String, limit: Int? = nil) -> MusicRequest {
        switch shelf {
        case .played:
            var result = section(.favorites, library: library, limit: limit ?? 200, sort: "DatePlayed", descending: true)
            result.parameters["filters"] = "IsPlayed"
            return result
        case .added, .released:
            return section(.albums, library: library, limit: limit ?? 20,
                           sort: shelf == .added ? "DateCreated" : "PremiereDate", descending: true)
        }
    }

    public static func browse(_ kind: MusicSection, library: String, sort: MusicSort = .title,
                              filter: MusicFilter = .init(), start: Int = 0, limit: Int = pageSize) -> MusicRequest {
        var result = section(kind, library: library, start: start, limit: limit, sort: sort.fields(for: kind),
                             descending: sort != .title && sort != .artist)
        if filter.favorites {
            if result.path == "Items" { result.parameters["filters"] = "IsFavorite" }
            else { result.parameters["isFavorite"] = "true" }
        }
        result.parameters["genreIds"] = filter.genreID
        if let first = filter.decade {
            result.parameters["years"] = (0..<10).map { String(first + $0) }.joined(separator: ",")
        }
        return result
    }

    public static func letterRequest(_ letter: String, section: MusicSection, library: String, filter: MusicFilter = .init()) -> MusicRequest {
        var result = browse(section, library: library, filter: filter, limit: 1)
        result.parameters["nameLessThan"] = letter.lowercased()
        result.parameters["enableImages"] = "false"
        result.parameters["enableUserData"] = "false"
        result.parameters["fields"] = "SortName"
        return result
    }

    private static let letters = "#ABCDEFGHIJKLMNOPQRSTUVWXYZ".map(String.init)

    public static func letterStarts(before: [Int], total: Int) -> [String: Int] {
        precondition(before.count == letters.count - 1)
        let starts = [0] + before + [total]
        var result: [String: Int] = [:]
        for index in letters.indices where starts[index] < starts[index + 1] {
            result[letters[index]] = starts[index]
        }
        return result
    }

    public static func letter(at index: Int, starts: [String: Int]) -> String? {
        letters.last { key in starts[key].map { $0 <= index } ?? false }
    }

    public static func photoArtists(albumArtistID: String?, artistID: String?) -> [String] {
        var seen = Set<String>()
        return [albumArtistID, artistID].compactMap { $0 }.filter {
            !$0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && seen.insert($0).inserted
        }
    }

    public static func photoArtists(_ item: MusicItem) -> [String] {
        switch item.type {
        case "MusicArtist": return [item.id]
        case "MusicAlbum": return photoArtists(albumArtistID: item.albumArtists.first?.id, artistID: nil)
        case "Audio": return photoArtists(albumArtistID: item.albumArtists.first?.id, artistID: item.artists.first?.id)
        default: return []
        }
    }

    public static func artistPhoto(_ artist: MediaItem) -> HeroImage? {
        guard artist.type == "MusicArtist", !artist.withholdsContainerArt else { return nil }
        return HeroImage(artist.id, "Backdrop", artist.backdropImageTags.first)
    }
}
