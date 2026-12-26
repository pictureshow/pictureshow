// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import UIKit
import CryptoKit
import PictureshowCore

/// Loads server artwork with the viewer's credentials (only ever sent to that viewer's server origin),
/// decodes it off the main thread and keeps it in memory and on disk.
actor ArtworkLoader {
    static let shared = ArtworkLoader()
    private final class ViewerCache {
        let memory = NSCache<NSURL, UIImage>()
        var requests: [URL: Task<UIImage?, Never>] = [:]
        let directory: URL
        init(directory: URL) {
            self.directory = directory
            memory.totalCostLimit = 40 * 1024 * 1024
        }
    }

    private var viewers: [String: ViewerCache] = [:]
    private let root = FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0]
        .appendingPathComponent("viewer-artwork", isDirectory: true)

    private func scope(_ account: Account) -> String {
        Self.digest(account.key + "\u{0}" + account.deviceID)
    }

    func clear(_ account: Account) {
        let key = scope(account)
        if let cache = viewers.removeValue(forKey: key) {
            cache.requests.values.forEach { $0.cancel() }
        }
        try? FileManager.default.removeItem(at: root.appendingPathComponent(key, isDirectory: true))
    }

    func image(_ url: URL, account: Account, client: JellyfinClient) async -> UIImage? {
        guard url.isFileURL || ServerURLs.isSameOrigin(account.server.url, url) else { return nil }
        let key = scope(account)
        let cache = viewers[key] ?? ViewerCache(directory: root.appendingPathComponent(key, isDirectory: true))
        viewers[key] = cache
        if let image = cache.memory.object(forKey: url as NSURL) { return image }
        if let task = cache.requests[url] { return await task.value }
        let file = cache.directory.appendingPathComponent(Self.digest(url.absoluteString))
        let task = Task<UIImage?, Never> {
            if url.isFileURL { return (try? Data(contentsOf: url)).flatMap(Self.decode) }
            // Kept from before pictures were checked, one can be cut short.
            if let data = try? Data(contentsOf: file), PictureData.whole(data), let image = Self.decode(data) { return image }
            guard let data = try? await client.imageData(account: account, url: url),
                  !Task.isCancelled, let image = Self.decode(data) else { return nil }
            if PictureData.whole(data) {
                try? FileManager.default.createDirectory(at: cache.directory, withIntermediateDirectories: true)
                try? data.write(to: file, options: .atomic)
            }
            return image
        }
        cache.requests[url] = task
        let image = await task.value
        guard viewers[key] === cache else { return nil }
        cache.requests[url] = nil
        if let image {
            cache.memory.setObject(image, forKey: url as NSURL, cost: image.cgImage.map { $0.bytesPerRow * $0.height } ?? 0)
        }
        return image
    }

    /// A viewer's own picture was changed here, at an address that stays the same.
    func forget(_ urls: [URL], account: Account) {
        guard let cache = viewers[scope(account)] else { return }
        for url in urls {
            cache.memory.removeObject(forKey: url as NSURL)
            try? FileManager.default.removeItem(at: cache.directory.appendingPathComponent(Self.digest(url.absoluteString)))
        }
    }

    private var rereadURLs = Set<String>()
    /// Reads a picture again whose address doesn't change with it, once while the app runs.
    func reread(_ url: URL, account: Account, client: JellyfinClient) async -> UIImage? {
        let key = scope(account)
        guard !url.isFileURL, rereadURLs.insert(key + url.absoluteString).inserted, let cache = viewers[key],
              let data = try? await client.imageData(account: account, url: url), let image = Self.decode(data), viewers[key] === cache else { return nil }
        if PictureData.whole(data) { try? data.write(to: cache.directory.appendingPathComponent(Self.digest(url.absoluteString)), options: .atomic) }
        cache.memory.setObject(image, forKey: url as NSURL, cost: image.cgImage.map { $0.bytesPerRow * $0.height } ?? 0)
        return image
    }

    private static func digest(_ value: String) -> String {
        SHA256.hash(data: Data(value.utf8)).map { String(format: "%02x", $0) }.joined()
    }

    private static func decode(_ data: Data) -> UIImage? {
        guard let image = UIImage(data: data) else { return nil }
        return image.preparingForDisplay() ?? image
    }
}

/// Which picture of an item to show.
enum ArtworkKind: Equatable {
    case poster, wide, backdrop, logo, thumb
}

extension JellyfinClient {
    /// URL for a kind of artwork, falling back the way Jellyfin's own clients do
    /// (an episode without a thumbnail shows its series art, a movie without a backdrop shows nothing).
    func artworkURL(account: Account, item: MediaItem, kind: ArtworkKind, width: Int) -> URL? {
        switch kind {
        case .poster: return imageURL(account: account, item: item, maxWidth: width)
        case .wide, .thumb: return imageURL(account: account, item: item, maxWidth: width, wide: true)
        case .backdrop, .logo:
            guard let ref = kind == .logo ? item.heroLogo : item.heroBackdrop else { return nil }
            return image(account: account, id: ref.itemId, type: ref.type == "Backdrop" ? "Backdrop/0" : ref.type, tag: ref.tag, width: width)
        }
    }

    func image(account: Account, id: String, type: String, tag: String?, width: Int) -> URL? {
        try? ServerURLs.endpoint(account.server, path: "Items/\(ServerURLs.encode(id))/Images/\(type)",
                                 query: (tag.map { [URLQueryItem(name: "tag", value: $0)] } ?? []) + [URLQueryItem(name: "maxWidth", value: String(width)), URLQueryItem(name: "quality", value: "85")])
    }
}

/// An artwork image that fills its frame, with a quiet placeholder while it loads or when there is none.
struct ArtworkImage: View {
    @EnvironmentObject private var app: AppModel
    let url: URL?
    var blurHash: String?
    var placeholderSymbol: String = "film"
    var contentMode: ContentMode = .fill
    /// Shown instead of the grey placeholder (used for title logos, where a tile would look broken).
    var fallbackText: String?
    /// Set when real art arrives, so a caller can drop a scrim that only makes sense over a picture.
    var loaded: Binding<Bool>?
    @State private var image: UIImage?
    @State private var preview: UIImage?
    @State private var presentedKey: String?
    private var key: String { (app.account?.key ?? "") + "\u{0}" + (url?.absoluteString ?? "") }

    var body: some View {
        // A filled image reports its overflowing size to the layout, which widened whole screens
        // (the Home hero ran off the iPhone). Filling a clear base keeps the size the caller proposed.
        // .clipped() trims the drawing but not touches or the accessibility frame, so a filled
        // poster also claimed taps meant for its neighbour. The overflow is decorative: no touches,
        // no VoiceOver frame; the clear base is the shape that takes the tap.
        Color.clear
            .overlay(alignment: contentMode == .fit ? .leading : .center) {
                content
                    .allowsHitTesting(false)
                    .accessibilityHidden(contentMode == .fill)
            }
            .clipped()
            .contentShape(Rectangle())
            .task(id: key) { await load() }
    }

    @ViewBuilder private var content: some View {
        ZStack {
            if presentedKey == key, let shown = image ?? preview {
                Image(uiImage: shown).resizable().aspectRatio(contentMode: contentMode)
                    .transition(.opacity)
            } else if let fallbackText {
                Text(fallbackText).look(.title)
                    .lineLimit(2).minimumScaleFactor(0.6).frame(maxWidth: .infinity, alignment: .leading)
            } else {
                Theme.surface
                Image(systemName: placeholderSymbol).font(.system(size: 28, weight: .light)).foregroundStyle(Theme.muted.opacity(0.6))
            }
        }
    }

    private func load() async {
        guard let url, let account = app.account, let client = app.client else { image = nil; loaded?.wrappedValue = false; return }
        let request = key
        presentedKey = request
        image = nil
        preview = nil
        loaded?.wrappedValue = false
        if let blurHash {
            let decoded = await Task.detached(priority: .utility) {
                guard let colors = ArtworkBlurHash(blurHash)?.pixels(width: 32, height: 18) else { return nil as UIImage? }
                let bytes: [UInt8] = colors.flatMap { [UInt8(($0 >> 16) & 255), UInt8(($0 >> 8) & 255), UInt8($0 & 255), UInt8(255)] }
                guard let provider = CGDataProvider(data: Data(bytes) as CFData),
                      let cg = CGImage(width: 32, height: 18, bitsPerComponent: 8, bitsPerPixel: 32, bytesPerRow: 128,
                                       space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.noneSkipLast.rawValue),
                                       provider: provider, decode: nil, shouldInterpolate: true, intent: .defaultIntent) else { return nil }
                return UIImage(cgImage: cg)
            }.value
            guard !Task.isCancelled, presentedKey == request else { return }
            preview = decoded
        }
        guard !Task.isCancelled, presentedKey == request else { return }
        let result = await ArtworkLoader.shared.image(url, account: account, client: client)
        guard !Task.isCancelled, presentedKey == request, app.account == account else { return }
        withAnimation(LookSettings.motion(.easeOut(duration: 0.2))) { image = result; loaded?.wrappedValue = result != nil }
    }
}

/// Where a picture is missing: a color of its own, the same as on Android, with the name on it where there is room.
struct NamedTint: View {
    let seed: String
    var name: String?
    var symbol: String?
    var body: some View {
        GeometryReader { box in
            let side = min(box.size.width, box.size.height)
            if let name, side >= platformValue(tv: 160, touch: 72) {
                // Printed on the picture, so it is sized to the picture and not to the viewer's text.
                Text(name).font(.system(size: min(side * 0.115, platformValue(tv: 32, touch: 22)), weight: .semibold)).foregroundStyle(.white)
                    .lineLimit(4).padding(side * 0.08).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomLeading)
            } else if let symbol {
                Image(systemName: symbol).font(.system(size: side * 0.36)).foregroundStyle(.white.opacity(0.7))
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .background(Self.color(seed)).accessibilityHidden(true)
    }

    /// Deep enough for white words in every hue.
    private static func color(_ seed: String) -> Color {
        let hash = seed.utf16.reduce(Int32(0)) { $0 &* 31 &+ Int32($1) }
        return Color(hue: Double((hash & 0x7FFF_FFFF) % 360) / 360, saturation: 0.55, brightness: 0.41)
    }
}
