// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(tvOS)
import Combine
import PictureshowCore
import SwiftUI

/// MUS-14: the song that is playing or paused stands on Home as a card in its first row, second in line, so the place the remote
/// starts on and the order of what was watched stay as they were.
struct HomeSong: Equatable {
    /// One id whatever the song: the card stays itself, and keeps the remote, when the next song starts.
    static let id = "music:now"
    private static let row = "listening"
    var card: MusicCard
    var playing: Bool
    /// Where it stands while it is paused. While it plays the card only says so, and Home stays still.
    var seconds: Double?
    var length: Double?
    /// The artist's wide photo for the top of Home.
    var photo: HeroImage?

    var item: MediaItem {
        // Not shown: server item type.
        var item = MediaItem(id: Self.id, name: card.title, type: "Audio")
        item.parentBackdropItemId = photo?.itemId
        item.parentBackdropImageTags = [photo?.tag].compactMap { $0 }
        return item
    }
    var line: String {
        // For translators: these two follow the artist's name on a song's card: "ABBA, playing", "ABBA, paused".
        let state = playing ? tr("playing") : tr("paused")
        return commas([card.artist?.nilIfBlank, state].compactMap { $0 })
    }
    var progress: Double? { seconds.flatMap { at in length.flatMap { $0 > 0 ? min(1, max(0, at / $0)) : nil } } }

    /// The first row with the song in second place. With nothing to go on with, it has a row of its own under the first.
    func joined(to rows: [HomeRow]) -> [HomeRow] {
        guard !rows.isEmpty else { return rows }
        var rows = rows
        guard let at = rows.firstIndex(where: { $0.id == "watching" }) ?? rows.firstIndex(where: { $0.id == "resume" }) else {
            rows.insert(HomeRow(id: Self.row, title: tr("Continue listening"), items: [item], wide: true), at: 1)
            return rows
        }
        let row = rows[at]
        rows[at] = HomeRow(id: row.id, title: row.title, items: Array(row.items.prefix(1)) + [item] + row.items.dropFirst(), library: row.library, wide: row.wide,
                           captions: row.captions, libraryNames: row.libraryNames)
        return rows
    }
}

/// The song Home shows, for pages that needn't follow its clock.
@MainActor final class HomeMusic: ObservableObject {
    @Published private(set) var song: HomeSong?
    private var watch: AnyCancellable?
    private var asked: String?

    func follow(_ app: AppModel) {
        guard watch == nil else { return }
        read(app)
        watch = app.music.objectWillChange.receive(on: DispatchQueue.main).sink { [weak self, weak app] _ in if let app { self?.read(app) } }
    }

    private func read(_ app: AppModel) {
        guard let music = app.music else { return }
        guard !music.putAway, let card = music.currentCard else { if song != nil { song = nil }; asked = nil; return }
        let playing = music.sounding
        let next = HomeSong(card: card, playing: playing, seconds: playing ? nil : music.positionSeconds, length: music.durationSeconds,
                            photo: song?.card.id == card.id ? song?.photo : nil)
        if next != song { song = next }
        if asked != card.id { asked = card.id; Task { await photo(app, card.id) } }
    }

    private func photo(_ app: AppModel, _ id: String) async {
        guard let account = app.account, let client = app.client,
              let item = try? await client.musicItems(account: account, ids: [id]).first else { return }
        for artist in MusicCatalog.photoArtists(item) {
            guard let found = try? await client.item(account: account, id: artist), let photo = MusicCatalog.artistPhoto(found) else { continue }
            if song?.card.id == id, app.account == account { song?.photo = photo }
            return
        }
    }
}

private struct HomeSongKey: EnvironmentKey { static let defaultValue: HomeSong? = nil }
extension EnvironmentValues {
    var homeSong: HomeSong? {
        get { self[HomeSongKey.self] }
        set { self[HomeSongKey.self] = newValue }
    }
}

/// The song's card: its cover over a soft copy of itself, as wide as the row's other cards.
struct HomeSongCard: View {
    @EnvironmentObject private var app: AppModel
    let song: HomeSong
    let wide: Bool
    let width: CGFloat
    @FocusState private var focused: Bool
    private var height: CGFloat { width * (wide ? 9 / 16 : 1.5) }

    var body: some View {
        VStack(alignment: .leading, spacing: Theme.captionSpacing) {
            Button {
                app.music.play()
                app.music.showingNowPlaying = true
            } label: { picture }
            .buttonStyle(.lookCard)
            .focused($focused)
            .accessibilityLabel(commas([song.card.title, song.line]))
            VStack(alignment: .leading, spacing: 2) {
                CardLine(song.card.title, .cardTitle).foregroundStyle(focused ? Theme.text : Theme.muted)
                CardLine(song.line, .small).foregroundStyle(Theme.muted)
            }
            .frame(width: width, alignment: .leading).environment(\.cardFocused, focused).accessibilityHidden(true)
        }
        .contextMenu {
            Button { app.music.putAwayFromHome() } label: { Label(tr("Remove from Home"), systemImage: "minus.circle") }
        }
    }

    private var picture: some View {
        let inset = DesignTokens.progressInset
        return ZStack {
            Theme.raised
            if song.card.art != nil {
                ArtworkImage(url: song.card.art, placeholderSymbol: "").frame(width: width, height: height).blur(radius: 40, opaque: true)
                Color.black.opacity(0.3)
            }
            MusicArtwork(url: song.card.art, name: song.card.album ?? song.card.title, seed: song.card.albumID ?? song.card.title)
                .frame(width: (wide ? height : width) * 0.72)
        }
        .frame(width: width, height: height).clipped()
        .overlay(alignment: .bottom) { if let progress = song.progress { ProgressStrip(value: progress).padding(inset) } }
        .overlay(alignment: .topTrailing) {
            Group { if song.playing { SongBars(moving: true) } else { Image(systemName: "play.fill") } }
                .font(.system(size: DesignTokens.badgeTick, weight: .bold)).foregroundStyle(Theme.text)
                .frame(width: DesignTokens.badgeSize, height: DesignTokens.badgeSize)
                .background(Circle().fill(DesignTokens.badge))
                .padding(DesignTokens.badgeInset)
        }
    }
}

/// The top of Home while the remote is on the song.
struct HomeSongHero: View {
    let song: HomeSong
    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Text(song.card.title).look(.pageName).foregroundStyle(Theme.text).lineLimit(2)
            if let artist = song.card.artist?.nilIfBlank { Text(artist).look(.button).foregroundStyle(Theme.text).lineLimit(1).padding(.top, 16) }
            Text([song.seconds.map { tr("Paused at {time}", ["time": Format.clock($0)]) } ?? tr("Playing now"), song.card.album?.nilIfBlank].compactMap { $0 }.joined(separator: " · "))
                .look(.facts).foregroundStyle(Theme.text).lineLimit(1).padding(.top, 8)
        }
        .padding(.horizontal, Theme.gutter)
        .frame(maxWidth: .infinity, minHeight: 428, maxHeight: 428, alignment: .bottomLeading)
    }
}

/// Behind it when the artist has no photo: the cover, softened, going over into the page as any picture there does.
struct HomeSongWash: View {
    let art: URL?
    var body: some View {
        ArtworkImage(url: art, placeholderSymbol: "").blur(radius: 80, opaque: true).opacity(0.6)
            .overlay(LinearGradient(colors: [Theme.background, Theme.background.opacity(0.6), .clear], startPoint: .leading, endPoint: .trailing))
            .overlay(LinearGradient(stops: [.init(color: .clear, location: 0.3), .init(color: Theme.background, location: 0.75)], startPoint: .top, endPoint: .bottom))
            .allowsHitTesting(false).accessibilityHidden(true)
    }
}
#endif
