// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import ImageIO
import PictureshowCore
import SwiftUI

/// A viewing session shares a small compressed-sheet cache. Metadata bounds are checked before ImageIO decodes pixels.
actor TrickplayFrames {
    static let shared = TrickplayFrames()
    private struct SheetKey: Hashable { let viewer: String; let url: URL }
    private final class KeyBox: NSObject {
        let key: SheetKey
        init(_ key: SheetKey) { self.key = key }
        override var hash: Int { key.hashValue }
        override func isEqual(_ object: Any?) -> Bool { (object as? KeyBox)?.key == key }
    }
    private let cache = NSCache<KeyBox, NSData>()
    private var reads: [SheetKey: Task<Data?, Never>] = [:]
    private var waiters: [CheckedContinuation<Void, Never>] = []
    init() { cache.totalCostLimit = 16 * 1024 * 1024 }

    private func sheet(_ key: SheetKey, account: Account, client: JellyfinClient) async -> Data? {
        while true {
            guard !Task.isCancelled else { return nil }
            if let data = cache.object(forKey: KeyBox(key)) { return data as Data }
            if let read = reads[key] { return await read.value }
            if reads.count < 2 { break }
            await withCheckedContinuation { waiters.append($0) }
        }
        let read = Task { try? await client.trickplayData(account: account, url: key.url) }
        reads[key] = read
        let data = await read.value
        reads[key] = nil
        if let data { cache.setObject(data as NSData, forKey: KeyBox(key), cost: data.count) }
        let waiting = waiters
        waiters.removeAll()
        for waiter in waiting { waiter.resume() }
        return data
    }

    func frame(url: URL, tile: TrickplayTile, account: Account, client: JellyfinClient) async -> UIImage? {
        guard let data = await sheet(SheetKey(viewer: account.key + "|" + account.deviceID, url: url), account: account, client: client),
              !Task.isCancelled, let source = CGImageSourceCreateWithData(data as CFData, nil),
              let properties = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any],
              let width = properties[kCGImagePropertyPixelWidth] as? Int, let height = properties[kCGImagePropertyPixelHeight] as? Int,
              width > 0, height > 0, width <= 16_000_000 / height,
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else { return nil }
        let rect = CGRect(x: tile.column * tile.info.width, y: tile.row * tile.info.height, width: tile.info.width, height: tile.info.height)
        guard CGRect(x: 0, y: 0, width: width, height: height).contains(rect), let crop = image.cropping(to: rect) else { return nil }
        return UIImage(cgImage: crop).preparingForDisplay()
    }
}

struct ResumeCardImage: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    let width: CGFloat
    @State private var frame: UIImage?
    @State private var painted: Key?
    /// The title's own picture stands in only for a frame that takes long or never comes, so a card doesn't change under the viewer.
    @State private var late = false
    private struct Key: Hashable { let viewer: String?; let url: URL?; let row: Int?; let column: Int? }

    var body: some View {
        let target = item.resumeFrame()
        let sheetURL = app.account.flatMap { account in target.flatMap { target in
            app.client?.trickplaySheetURL(account: account, itemID: item.id, mediaSourceID: target.source, width: target.tile.info.width, sheet: target.tile.sheet)
        } }
        let key = Key(viewer: app.account?.key, url: sheetURL, row: target?.tile.row, column: target?.tile.column)
        ZStack {
            if target == nil || late {
                ArtworkImage(url: app.account.flatMap { app.client?.artworkURL(account: $0, item: item, kind: .wide, width: Int(width * 2)) }, placeholderSymbol: item.symbol)
            } else { Theme.surface }
            if painted == key, let frame {
                Color.clear.overlay { Image(uiImage: frame).resizable().scaledToFill().allowsHitTesting(false) }.clipped()
            }
        }
        .task(id: key) {
            guard let url = sheetURL, let target, let account = app.account, let client = app.client else { frame = nil; painted = nil; return }
            let wait = Task { try? await Task.sleep(for: .milliseconds(900)); if !Task.isCancelled { late = true } }
            defer { wait.cancel() }
            let image = await TrickplayFrames.shared.frame(url: url, tile: target.tile, account: account, client: client)
            guard !Task.isCancelled, app.account == account else { return }
            frame = image
            painted = key
            if image == nil { late = true }
        }
    }
}
