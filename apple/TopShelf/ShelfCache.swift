// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Only the app can fetch media. The extension gets a short-lived list and local images.
struct ShelfCache: Codable {
    struct Entry: Codable {
        let token: UUID
        let itemID: String
        let title: String
        let progress: Double
    }
    let expires: Date
    let entries: [Entry]
    /// The row's name in the language Pictureshow speaks. The extension has no words of its own.
    var heading: String?

    static var directory: URL? {
        FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: "group.app.pictureshow.shelf")?
            .appendingPathComponent("Library/Caches/Watching", isDirectory: true)
    }
    static func read() -> ShelfCache? {
        guard let directory, let data = try? Data(contentsOf: directory.appendingPathComponent("index.json")),
              let cache = try? JSONDecoder().decode(Self.self, from: data), cache.expires > Date() else { return nil }
        return cache
    }
}
