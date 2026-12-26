// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// A title's card picture. A playlist's is made of what is in it (BROWSE-09), since the server's own may show hidden titles.
struct ItemArtwork: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    var wide = false
    /// In pixels.
    let width: Int
    @State private var pictures: [HeroImage] = []

    var body: some View {
        if item.needsPlaylistCollage {
            ArtworkImage(url: nil, placeholderSymbol: pictures.isEmpty ? item.symbol : "")
                .overlay { CollageArt(pictures: pictures, width: width) }
                .task(id: [app.account?.key ?? "", item.id, String(app.playlistEdits)]) { await load() }
        } else {
            ArtworkImage(url: app.account.flatMap { app.client?.artworkURL(account: $0, item: item, kind: wide ? .wide : .poster, width: width) }, placeholderSymbol: item.symbol)
        }
    }

    private func load() async {
        guard let account = app.account, let client = app.client else { return }
        // What is kept stands at once; after a few minutes it is read again, as the playlist can change elsewhere.
        if let kept = app.libraryPictures[account.key]?[item.id] {
            pictures = kept
            if let read = app.playlistsRead[item.id], read.timeIntervalSinceNow > -300 { return }
        }
        guard let read = try? await client.playlistArt(account: account, playlist: item.id), !Task.isCancelled, app.account == account else { return }
        app.libraryPictures[account.key, default: [:]][item.id] = read
        app.playlistsRead[item.id] = Date()
        pictures = read
    }
}

/// One picture fills the card, two stand side by side, three are a tall one beside two, four a square of four.
struct CollageArt: View {
    @EnvironmentObject private var app: AppModel
    let pictures: [HeroImage]
    /// Of the whole card, in pixels.
    let width: Int

    var body: some View {
        switch pictures.count {
        case 0: EmptyView()
        case 1: tile(0, width)
        case 2: HStack(spacing: 0) { tile(0, width); tile(1, width) }
        case 3: HStack(spacing: 0) { tile(0, width); VStack(spacing: 0) { tile(1, width / 2); tile(2, width / 2) } }
        default:
            VStack(spacing: 0) {
                HStack(spacing: 0) { tile(0, width / 2); tile(1, width / 2) }
                HStack(spacing: 0) { tile(2, width / 2); tile(3, width / 2) }
            }
        }
    }

    private func tile(_ index: Int, _ pixels: Int) -> some View {
        let picture = pictures[index]
        return ArtworkImage(url: app.account.flatMap {
            app.client?.image(account: $0, id: picture.itemId, type: picture.type == "Backdrop" ? "Backdrop/0" : picture.type, tag: picture.tag, width: pixels)
        }, fallbackText: "").clipped()
    }
}
