// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// What a title's More menu asks of the server: the video playlists it can join, and this viewer's rating of it.
extension JellyfinClient {
    /// The viewer's own playlists for video, by name. One somebody else made and only shows this viewer is left out.
    public func videoPlaylists(account: Account) async throws -> [MediaItem] {
        let data = try await request(account: account, path: "Items", query: [
            URLQueryItem(name: "includeItemTypes", value: "Playlist"), URLQueryItem(name: "recursive", value: "true"),
            URLQueryItem(name: "sortBy", value: "SortName"), URLQueryItem(name: "sortOrder", value: "Ascending"),
            URLQueryItem(name: "limit", value: "500"), URLQueryItem(name: "enableUserData", value: "false")
        ])
        let all = try JSONDecoder().decode(ItemPage.self, from: data).items.filter { $0.mediaType?.lowercased() != "audio" }
        var mine: [MediaItem] = []
        for start in stride(from: 0, to: all.count, by: 8) {
            let some = Array(all[start..<min(start + 8, all.count)])
            let allowed = await withTaskGroup(of: String?.self) { group in
                for list in some { group.addTask { await self.playlistCanEdit(account: account, playlist: list.id) ? list.id : nil } }
                return await group.reduce(into: Set<String>()) { if let id = $1 { $0.insert(id) } }
            }
            mine += some.filter { allowed.contains($0.id) }
        }
        return mine
    }

    /// A new playlist is its maker's alone.
    public func createVideoPlaylist(account: Account, name: String, item: String) async throws {
        _ = try await request(account: account, path: "Playlists", method: "POST",
                              body: ["Name": name, "MediaType": "Video", "UserId": account.userId, "Ids": [item], "IsPublic": false], includeUserID: false)
    }

    /// Nil takes the rating away.
    public func rate(account: Account, itemID: String, likes: Bool?) async throws {
        _ = try await request(account: account, path: "UserItems/\(ServerURLs.encode(itemID))/Rating", method: likes == nil ? "DELETE" : "POST",
                              query: likes.map { [URLQueryItem(name: "likes", value: String($0))] } ?? [])
    }
}
