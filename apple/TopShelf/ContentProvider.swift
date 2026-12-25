// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import TVServices

final class ContentProvider: TVTopShelfContentProvider {
    override func loadTopShelfContent() async -> (any TVTopShelfContent)? {
        guard let cache = ShelfCache.read(), let directory = ShelfCache.directory else { return nil }
        let cards = cache.entries.compactMap { entry -> TVTopShelfSectionedItem? in
            let id = entry.token.uuidString
            let image = directory.appendingPathComponent(id + ".jpg")
            guard FileManager.default.fileExists(atPath: image.path),
                  let url = URL(string: "pictureshow://continue/\(id)") else { return nil }
            let item = TVTopShelfSectionedItem(identifier: id)
            item.title = entry.title
            item.expirationDate = cache.expires
            item.imageShape = .hdtv
            item.playbackProgress = entry.progress
            item.setImageURL(image, for: .screenScale1x)
            item.setImageURL(image, for: .screenScale2x)
            item.playAction = TVTopShelfAction(url: url)
            item.displayAction = TVTopShelfAction(url: url)
            return item
        }
        guard !cards.isEmpty else { return nil }
        let section = TVTopShelfItemCollection(items: cards)
        // Not shown: a list an older version left has no name for its row.
        section.title = cache.heading ?? "Continue watching"
        return TVTopShelfSectionedContent(sections: [section])
    }
}
