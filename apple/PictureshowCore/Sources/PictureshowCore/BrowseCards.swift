// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension Catalog {
    public enum LibraryTab: String, Sendable {
        case recommended = "Recommended", library = "Library", collections = "Collections", genres = "Genres"
    }

    public static func libraryTabs(collectionType: String?, collections: Int?, genres: Int?) -> [LibraryTab] {
        guard collectionType == "movies" || collectionType == "tvshows" else { return [] }
        var tabs: [LibraryTab] = [.recommended, .library]
        if (collections ?? 0) > 0 { tabs.append(.collections) }
        if (genres ?? 0) > 0 { tabs.append(.genres) }
        return tabs
    }

    /// Retain a populated tab while reloading or showing an empty filter result.
    public static func libraryTabCount(heldAny: Bool, total: Int, settled: Bool) -> Int? {
        heldAny ? max(total, 1) : (settled ? total : nil)
    }

    public static func libraryRailIcon(collectionType: String?, name: String? = nil) -> String {
        if name?.lowercased().contains("youtube") == true { return "videos" }
        switch collectionType?.lowercased() {
        case "movies": return "movies"
        case "tvshows": return "shows"
        case "music": return "music"
        case "homevideos", "musicvideos": return "videos"
        case "boxsets": return "collection"
        case "playlists": return "playlist"
        case "photos": return "photos"
        case "books": return "books"
        case "livetv": return "live-tv"
        default: return "folder"
        }
    }

    public static func letterRailShown(sortBy: String, available: [String], total: Int? = nil) -> Bool {
        sortBy == "SortName" && available.count >= 2 && (total ?? 30) >= 30
    }

    public static func playlistCollageRequest(_ playlist: String) -> MusicRequest {
        MusicRequest(path: "Playlists/\(playlist)/Items", parameters: [
            "startIndex": "0", "limit": "24", "fields": "PrimaryImageAspectRatio", "enableImageTypes": "Primary,Backdrop,Thumb",
            "imageTypeLimit": "1", "enableUserData": "false", "enableTotalRecordCount": "false"
        ])
    }

    /// Read only the entries this viewer can see. A playlist's server mosaic may include hidden titles.
    public static func playlistCollage(_ children: [MediaItem]) -> [HeroImage] {
        var tiles: [HeroImage] = []
        for item in children where !item.withholdsContainerArt {
            let poster = item.type == "Episode" ? HeroImage(item.seriesId, "Primary", item.seriesPrimaryImageTag) : nil
            if let tile = poster ?? item.cardImage(wide: false), !tiles.contains(tile) {
                tiles.append(tile)
                if tiles.count == 4 { break }
            }
        }
        return tiles
    }

    public static func voiceSearchQuery(_ results: [String]?) -> String? {
        for result in results ?? [] {
            let words = result.replacingOccurrences(of: #"[ \t\n\x0B\f\r]+"#, with: " ", options: .regularExpression)
                .trimmingCharacters(in: .whitespacesAndNewlines)
            let query = String(decoding: words.utf16.prefix(200), as: UTF16.self).trimmingCharacters(in: .whitespacesAndNewlines)
            if !query.isEmpty { return query }
        }
        return nil
    }
}

extension JellyfinClient {
    /// The pictures a playlist's card is made of, from the entries this viewer can see.
    public func playlistArt(account: Account, playlist: String) async throws -> [HeroImage] {
        let asked = Catalog.playlistCollageRequest(playlist)
        let data = try await request(account: account, path: asked.path, query: asked.parameters.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) })
        struct Page: Decodable { let items: [MediaItem]; enum CodingKeys: String, CodingKey { case items = "Items" } }
        return Catalog.playlistCollage(try JSONDecoder().decode(Page.self, from: data).items)
    }
}

extension MediaItem {
    public var needsPlaylistCollage: Bool { type == "Playlist" && withholdsContainerArt }
}
