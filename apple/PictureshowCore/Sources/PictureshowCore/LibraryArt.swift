// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// CAT-20: the read a library's tile takes its picture from.
public struct LibraryArtQuery: Equatable, Sendable {
    public let types: String
    public let sortBy: String
    /// How many of a library's newest titles to read: the newest few can lack a backdrop.
    static let limit = 12
}

extension MediaItem {
    /// The library's newest titles, read as this viewer: the server's own picture of a library is withheld (ACCESS-01,
    /// it can be built from titles this viewer may not see). Nil for a library whose tile keeps its icon.
    public var libraryArtQuery: LibraryArtQuery? {
        guard type == "CollectionFolder" || type == "UserView" else { return nil }
        switch collectionType?.trimmingCharacters(in: .whitespacesAndNewlines) ?? "" {
        case "movies": return LibraryArtQuery(types: "Movie", sortBy: "DateCreated")
        // A show counts as new when it last got an episode.
        case "tvshows": return LibraryArtQuery(types: "Series", sortBy: "DateLastContentAdded")
        case "music": return LibraryArtQuery(types: "MusicAlbum", sortBy: "DateCreated")
        case "boxsets": return LibraryArtQuery(types: "BoxSet", sortBy: "DateCreated")
        case "homevideos", "musicvideos": return LibraryArtQuery(types: "Movie,Video,MusicVideo", sortBy: "DateCreated")
        case "books": return LibraryArtQuery(types: "Book", sortBy: "DateCreated")
        case "": return LibraryArtQuery(types: "Movie,Series", sortBy: "DateCreated")
        default: return nil
        }
    }
}

extension Catalog {
    /// CAT-20: the first backdrop among [titles] (newest first), or with none the first two different covers side by side.
    public static func libraryArt(_ titles: [MediaItem]) -> [HeroImage] {
        let shown = titles.filter { !$0.withholdsContainerArt }
        if let wide = shown.lazy.compactMap({ HeroImage($0.id, "Backdrop", $0.backdropImageTags.first) }).first { return [wide] }
        var covers: [HeroImage] = []
        for title in shown {
            guard let cover = HeroImage(title.id, "Primary", title.imageTags["Primary"]), !covers.contains(where: { $0.tag == cover.tag }) else { continue }
            covers.append(cover)
            if covers.count == 2 { break }
        }
        return covers
    }
}

extension JellyfinClient {
    public func libraryArt(account: Account, library: MediaItem) async throws -> [HeroImage] {
        guard let query = library.libraryArtQuery else { return [] }
        return Catalog.libraryArt(try await browsePage(account: account, parentID: library.id, limit: LibraryArtQuery.limit, sortBy: query.sortBy,
                                                       descending: true, recursive: true, includeItemTypes: query.types).items)
    }
}
