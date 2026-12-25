// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// What was played, added and released in a music library, and a mix made from it (MUS-15's first tab).
@MainActor final class MusicForYouModel: ObservableObject {
    struct Shelf: Identifiable {
        enum Kind: String { case played, added, artists, albums, released }
        let kind: Kind
        let items: [MusicItem]
        var id: String { kind.rawValue }
        var title: String {
            switch kind {
            case .played: tr("Recently played")
            case .added: tr("Recently added")
            case .artists: tr("Most played artists")
            case .albums: tr("Most played albums")
            case .released: tr("New releases")
            }
        }
    }
    @Published private(set) var shelves: [Shelf] = []
    @Published private(set) var mix: [MusicItem] = []
    @Published private(set) var mixSeed: String?
    var mixTitle: String { mixSeed.map { tr("Instant mix · {title}", ["title": $0]) } ?? tr("Instant mix") }
    @Published private(set) var loading = true
    @Published private(set) var error: String?
    private var loaded = false

    func load(app: AppModel, library: String, again: Bool = false) async {
        guard again || !loaded, let account = app.account, let client = app.client else { return }
        loading = true; error = nil
        func read(_ request: MusicRequest) async -> Result<[MusicItem], Error> {
            do { return .success(try await client.musicPage(account: account, request: request).items) } catch { return .failure(error) }
        }
        func rows(_ answer: Result<[MusicItem], Error>) -> [MusicItem] { (try? answer.get()) ?? [] }
        async let playedAnswer = read(MusicCatalog.recentlyPlayed(library: library))
        async let addedAnswer = read(MusicCatalog.section(.albums, library: library, limit: 20, sort: "DateCreated,SortName", descending: true))
        async let releasedAnswer = read(MusicCatalog.section(.albums, library: library, limit: 20, sort: "PremiereDate,ProductionYear,SortName", descending: true))
        async let topAnswer = read(MusicCatalog.mostPlayedSongs(library: library))
        async let lovedAnswer = read(MusicCatalog.section(.favorites, library: library, limit: 20))
        let first = await [playedAnswer, addedAnswer, releasedAnswer]
        guard !Task.isCancelled else { return }
        if case .failure(ClientError.invalidCredentials) = first[0] { return app.expire(account) }
        let played = await tiles(rows(first[0]), client: client, account: account), added = rows(first[1]), released = rows(first[2])
        // The first rows stand while the rest is still being asked for.
        show(played: played, added: added, released: released, artists: [], albums: [])
        if !shelves.isEmpty { loading = false }

        let songs = rows(await topAnswer), loved = rows(await lovedAnswer)
        async let albums = cards(Catalog.mostPlayed(.albums, tracks: songs), client: client, account: account)
        async let artists = cards(Catalog.mostPlayed(.artists, tracks: songs), client: client, account: account)
        // Some songs have nothing like them on the server: the next one played makes the mix then.
        var tracks: [MusicItem] = [], seed: MusicItem?, asked = Set<String>()
        for one in songs + loved + added where one.isAvailable && asked.count < 4 && asked.insert(one.track.albumID ?? one.id).inserted {
            var seen = Set<String>()
            let found = rows(await read(MusicCatalog.instantMix(one.id))).filter { $0.isTrack && $0.isAvailable && seen.insert($0.id).inserted }
            if found.count >= 8 { tracks = Array(found.prefix(24)); seed = one; break }
        }
        let topAlbums = await albums, topArtists = await artists
        guard !Task.isCancelled else { return }
        mix = tracks
        mixSeed = seed.flatMap { $0.name.nilIfBlank }
        show(played: played, added: added, released: released, artists: topArtists, albums: topAlbums)
        loading = false
        if shelves.isEmpty, mix.isEmpty, case .failure(let why)? = first.first(where: { if case .failure = $0 { return true }; return false }) { error = why.localizedDescription } else { loaded = true }
    }

    private func show(played: [MusicItem], added: [MusicItem], released: [MusicItem], artists: [MusicItem], albums: [MusicItem]) {
        shelves = [Shelf(kind: .played, items: played), Shelf(kind: .added, items: added),
                   Shelf(kind: .artists, items: artists), Shelf(kind: .albums, items: albums),
                   Shelf(kind: .released, items: released)].filter { !$0.items.isEmpty }
    }

    private func cards(_ ids: [String], client: JellyfinClient, account: Account) async -> [MusicItem] {
        guard !ids.isEmpty else { return [] }
        let found = Dictionary(((try? await client.musicItems(account: account, ids: ids)) ?? []).map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        return ids.compactMap { found[$0] }
    }

    /// One tile per album, newest first; a lone song stays the song.
    private func tiles(_ played: [MusicItem], client: JellyfinClient, account: Account) async -> [MusicItem] {
        let tiles = MusicCatalog.recentlyPlayed(played.map(\.track))
        let known = Dictionary(played.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
        let albums = await cards(tiles.map(\.id).filter { known[$0] == nil }, client: client, account: account)
        return tiles.compactMap { tile in known[tile.id] ?? albums.first { $0.id == tile.id } }
    }
}

struct MusicForYou: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var model: MusicForYouModel
    let library: String
    @State private var now = MusicMark.Now()

    var body: some View {
        LazyVStack(alignment: .leading, spacing: Theme.shelfSpacing) {
            if model.shelves.isEmpty, model.mix.isEmpty {
                if model.loading { ProgressView(tr("Loading music…")).frame(maxWidth: .infinity).padding(40) }
                else if let error = model.error {
                    VStack(spacing: 12) {
                        MusicNotice(text: error)
                        Button(tr("Try again")) { Task { await model.load(app: app, library: library, again: true) } }.secondaryAction()
                    }.frame(maxWidth: .infinity)
                } else { MusicNotice(text: tr("Play some music and it will show up here.")) }
            }
            ForEach(model.shelves) { shelf in
                row(shelf)
                if shelf.id == lastBeforeMix, !model.mix.isEmpty { mix }
            }
        }
        .onReceive(app.music.mark.$now) { now = $0 }
        .task { await model.load(app: app, library: library) }
    }

    private var lastBeforeMix: String? { model.shelves.last { ["played", "added"].contains($0.id) }?.id ?? model.shelves.first?.id }

    private func row(_ shelf: MusicForYouModel.Shelf) -> some View {
        VStack(alignment: .leading, spacing: Theme.headingSpacing) {
            SectionHeader(title: shelf.title).padding(.horizontal, Theme.gutter)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(alignment: .top, spacing: Theme.cardSpacing) {
                    ForEach(shelf.items) { item in
                        Group {
                            if item.isTrack { MusicSongCard(item: item) { play(shelf.items.filter(\.isTrack), from: item, context: "shelf:\(shelf.id)", name: shelf.title) } }
                            else { MusicCardLink(item: item, library: library) }
                        }
                        .frame(width: platformValue(tv: 260, touch: 132))
                    }
                }
                .padding(.horizontal, Theme.gutter).padding(.vertical, platformValue(tv: 20, touch: 0))
            }
            .scrollClipDisabled()
        }
        #if os(tvOS)
        .focusSection()
        #endif
    }

    private var mix: some View {
        VStack(alignment: .leading, spacing: Theme.headingSpacing) {
            HStack {
                SectionHeader(title: model.mixTitle).lineLimit(1)
                Spacer(minLength: 12)
                Button { play(model.mix, from: nil, context: "mix:for-you", name: model.mixTitle) } label: { Label(tr("Play"), systemImage: "play.fill") }.secondaryAction()
                    .accessibilityLabel(tr("Play {name}", ["name": model.mixTitle]))
            }
            .padding(.horizontal, Theme.gutter)
            VStack(spacing: 0) {
                ForEach(model.mix.prefix(platformValue(tv: 5, touch: 6))) { song in
                    MusicTrackRow(item: song, showsArt: true, library: library, lit: now.song == song.id ? now.sounding : nil) {
                        play(model.mix, from: song, context: "mix:for-you", name: model.mixTitle)
                    }
                }
            }
            .padding(.horizontal, platformValue(tv: Theme.gutter - 20, touch: 0))
        }
        #if os(tvOS)
        .focusSection()
        #endif
    }

    private func play(_ songs: [MusicItem], from: MusicItem?, context: String, name: String) {
        guard let account = app.account else { return }
        app.music.request(MusicPlay(owner: account.key, tracks: songs.filter(\.isAvailable).map { $0.card(account.server.url) }, start: from.flatMap { one in songs.filter(\.isAvailable).firstIndex { $0.id == one.id } }, context: context, contextName: name))
    }
}

/// A song among covers: it plays, and says so with the sign on its art.
private struct MusicSongCard: View {
    @EnvironmentObject private var app: AppModel
    let item: MusicItem
    let play: () -> Void
    var body: some View {
        let url = app.account.flatMap { item.track.imageURL(server: $0.server.url, width: 480) }
        #if os(tvOS)
        VStack(alignment: .leading, spacing: 12) {
            Button(action: play) { art(url) }.buttonStyle(.lookCard).accessibilityLabel(tr("Play {name}", ["name": item.name]))
            words
        }
        #else
        Button(action: play) { VStack(alignment: .leading, spacing: 6) { art(url); words } }.buttonStyle(.plain)
        #endif
    }
    private func art(_ url: URL?) -> some View {
        MusicArtwork(url: url, symbol: item.symbol, name: item.printedName, seed: item.track.albumID ?? item.id)
            .overlay(alignment: .bottomTrailing) {
                Image(systemName: "play.circle.fill").symbolRenderingMode(.palette).foregroundStyle(.white, .black.opacity(0.6))
                    .font(.system(size: platformValue(tv: 44, touch: 26))).padding(platformValue(tv: 12, touch: 6)).accessibilityHidden(true)
            }
    }
    private var words: some View {
        VStack(alignment: .leading, spacing: 2) {
            Text(item.name).look(.note, .semibold).lineLimit(1)
            if let subtitle = item.subtitle { Text(subtitle).look(.small).foregroundStyle(Theme.muted).lineLimit(1) }
        }
    }
}
