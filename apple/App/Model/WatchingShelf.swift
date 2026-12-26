// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(tvOS)
import PictureshowCore
import TVServices
import UIKit

@MainActor enum WatchingShelf {
    private static var refresh: Task<Void, Never>?

    static func clear() {
        refresh?.cancel()
        if let directory = ShelfCache.directory { try? FileManager.default.removeItem(at: directory) }
        TVTopShelfContentProvider.topShelfContentDidChange()
    }

    static func publish(_ titles: [MediaItem], account: Account, app: AppModel) {
        guard app.account == account else { return }
        guard !app.pins.hasPin(account.key), !app.pins.unreadable.contains(account.key), !titles.isEmpty,
              let directory = ShelfCache.directory, let client = app.client else { clear(); return }
        refresh?.cancel()
        refresh = Task {
            try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
            var entries: [ShelfCache.Entry] = []
            for title in titles.prefix(10) {
                guard !Task.isCancelled else { return }
                guard let url = client.artworkURL(account: account, item: title, kind: .wide, width: 800),
                      let data = try? await client.imageData(account: account, url: url), PictureData.whole(data),
                      let jpeg = UIImage(data: data)?.jpegData(compressionQuality: 0.86) else { continue }
                guard !Task.isCancelled else { return }
                let token = UUID()
                do { try jpeg.write(to: directory.appendingPathComponent(token.uuidString + ".jpg"), options: .atomic) }
                catch { continue }
                entries.append(.init(token: token, itemID: title.id, title: title.seriesName ?? title.name, progress: title.progress))
            }
            guard !Task.isCancelled, app.account == account, !app.pins.hasPin(account.key) else { return }
            let cache = ShelfCache(expires: Date().addingTimeInterval(86400), entries: entries, heading: tr("Continue watching"))
            do {
                try JSONEncoder().encode(cache).write(to: directory.appendingPathComponent("index.json"), options: .atomic)
                let keep = Set(entries.map { $0.token.uuidString + ".jpg" })
                for file in try FileManager.default.contentsOfDirectory(at: directory, includingPropertiesForKeys: nil)
                    where file.pathExtension == "jpg" && !keep.contains(file.lastPathComponent) {
                    try? FileManager.default.removeItem(at: file)
                }
            } catch { clear(); return }
            TVTopShelfContentProvider.topShelfContentDidChange()
        }
    }

    static func open(_ url: URL, app: AppModel) async {
        guard url.scheme == "pictureshow", url.host == "continue", let token = UUID(uuidString: url.lastPathComponent),
              let entry = ShelfCache.read()?.entries.first(where: { $0.token == token }),
              let account = app.account, !app.pins.hasPin(account.key), app.pastPinGate(account),
              let client = app.client, let item = try? await client.item(account: account, id: entry.itemID),
              app.account == account, app.pastPinGate(account), app.player == nil else { return }
        app.play(item)
    }
}
#endif
