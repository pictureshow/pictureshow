#if os(tvOS)
// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// Every music page on TV (MUS-13): the artist's photo and the name at left over the page's buttons, the songs or the albums at
/// right. While this page's music plays, Play is Now playing and opens the player.
struct MusicDetailView: View {
    private enum Spot: Hashable { case play }
    @EnvironmentObject private var app: AppModel
    @StateObject private var model: MusicDetailModel
    @StateObject private var photo = MusicPhoto()
    @State private var now = MusicMark.Now()
    @State private var picking = false
    @State private var renaming = false
    @State private var showingMore = false
    @State private var after: (() -> Void)?
    @State private var newName = ""
    @State private var opened = false
    @FocusState private var focus: Spot?
    @AppStorage(LookSettings.backdrops) private var backdrops = true

    init(route: MusicRoute) { _model = StateObject(wrappedValue: MusicDetailModel(route: route)) }

    private var name: String { model.header?.name ?? model.route.name }
    private var isArtist: Bool { model.route.kind == "MusicArtist" }
    private var isAlbum: Bool { model.route.kind == "MusicAlbum" }
    private var here: Bool { now.song != nil && now.context == "\(model.route.kind):\(model.route.id)" }
    private var face: MusicItem? {
        switch model.route.kind {
        // Not shown: server item type.
        case "Playlist": model.tracks.first
        case "MusicGenre": model.albums.first
        default: model.header
        }
    }
    private func art(_ item: MusicItem?, _ width: Int) -> URL? { app.account.flatMap { a in item?.track.imageURL(server: a.server.url, width: width) } }

    var body: some View {
        HStack(alignment: .bottom, spacing: 60) {
            VStack(alignment: .leading, spacing: 36) {
                title
                actions
            }
            .frame(width: 860, alignment: .leading).frame(maxHeight: .infinity, alignment: .bottomLeading)
            .padding(.bottom, 76).focusSection()
            ScrollView {
                content.padding(.top, 130).padding(.bottom, 90)
                    // It leaves with the first songs instead of standing on them.
                    .overlay(alignment: .topTrailing) { CornerClock().padding(.trailing, -(Theme.gutter - 20)) }
            }
            .scrollClipDisabled()
            .frame(maxWidth: .infinity, maxHeight: .infinity).focusSection()
        }
        .padding(.leading, Theme.gutter).padding(.trailing, Theme.gutter - 20)
        .ignoresSafeArea()
        .background { stage.ignoresSafeArea() }
        .defaultFocus($focus, .play)
        .onAppear { if !opened { opened = true; focus = .play } }
        .modifier(WithoutBar())
        .onPlayPauseCommand { if now.song != nil { app.music.toggle() } }
        .task { await model.load(app: app) }
        .task(id: face?.id) { if backdrops, let face { await photo.load(app: app, face, cover: art(face, 160)) } }
        .onReceive(app.music.mark.$now) { now = $0 }
        .fullScreenCover(isPresented: $showingMore, onDismiss: { after?(); after = nil }) { TVPanel(name) { more } }
        .lookSheet(isPresented: $picking) { PlaylistPicker(tracks: model.playable).environmentObject(app) }
        .alert(tr("Rename playlist"), isPresented: $renaming) {
            TextField(tr("Name"), text: $newName)
            Button(tr("Rename")) { Task { await model.rename(app: app, to: newName) } }
            Button(tr("Cancel"), role: .cancel) {}
        }
    }

    private var stage: some View {
        MusicStage(photo: photo).offset(x: -300)
            .overlay {
                LinearGradient(stops: [.init(color: .clear, location: 0.3), .init(color: Theme.background.opacity(0.7), location: 0.68), .init(color: Theme.background.opacity(0.94), location: 1)],
                               startPoint: .top, endPoint: .bottom)
                LinearGradient(stops: [.init(color: .clear, location: 0.3), .init(color: Theme.background.opacity(0.86), location: 0.54), .init(color: Theme.background, location: 0.82)],
                               startPoint: .leading, endPoint: .trailing)
            }
    }

    private var title: some View {
        HStack(alignment: .bottom, spacing: 32) {
            if !isArtist && model.route.kind != "MusicGenre" {
                MusicArtwork(url: art(model.header, 600), symbol: model.header?.symbol ?? "music.note", name: name, seed: model.header == nil ? nil : model.route.id).frame(width: 232).shadow(color: .black.opacity(0.4), radius: 24, y: 10)
            } else if isArtist, photo.picture?.soft == true || !backdrops {
                MusicArtwork(url: art(model.header, 600), symbol: "music.mic", seed: model.header == nil ? nil : model.route.id).frame(width: 232).clipShape(Circle())
            }
            VStack(alignment: .leading, spacing: 6) {
                Text(name).look(name.count > 24 ? .pageName : .title).lineLimit(name.count > 52 ? 7 : 3).minimumScaleFactor(0.6).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                if isAlbum, let artist = model.header?.subtitle { Text(artist).look(.rowHeading, .semibold).lineLimit(1) }
                Text(model.notice ?? facts ?? " ").look(.facts).foregroundStyle(model.notice == nil ? Theme.muted : Theme.warning).lineLimit(3)
            }
        }
    }

    private var facts: String? {
        guard let h = model.header, !model.loading else { return nil }
        let length = model.tracks.compactMap(\.runTimeTicks).reduce(0, +)
        return [isAlbum ? h.productionYear.map(String.init) : nil,
                model.albums.isEmpty ? nil : trn(model.albums.count, "{n} album", "{n} albums", ["n": counted(model.albums.count)]),
                model.tracks.isEmpty ? nil : trn(model.tracks.count, "{n} song", "{n} songs", ["n": counted(model.tracks.count)]),
                isArtist || length == 0 ? nil : Format.runtime(length)].compactMap { $0 }.joined(separator: " · ").nilIfBlank
    }

    private var playLabel: String {
        if here && now.sounding { return tr("Now playing") }
        // For translators: the button that plays this album on from where it was paused.
        if here && now.underway { return tr("Continue") }
        return tr("Play")
    }

    private var actions: some View {
        HStack(alignment: .top, spacing: 16) {
            Button {
                if here { if !now.sounding { app.music.play() }; app.music.showingNowPlaying = true } else if !model.loading { model.play(app: app) }
            } label: {
                Label(playLabel, systemImage: here && now.sounding ? "waveform" : "play.fill")
            }
            .primaryAction().focused($focus, equals: .play).accessibilityIdentifier("music:play")
            HStack(alignment: .top, spacing: 0) {
                Button { model.play(app: app, shuffle: true) } label: { Label(tr("Shuffle"), systemImage: "shuffle") }.roundAction().disabled(model.playable.count < 2)
                if model.route.kind != "MusicGenre" {
                    let loved = model.header?.isFavorite == true
                    // For translators: the button with a heart that keeps a title among the favorites.
                    Button { Task { await model.toggleFavorite(app: app) } } label: { Label(tr("Favorite"), systemImage: loved ? "heart.fill" : "heart") }
                        .roundAction(on: loved).accessibilityLabel(loved ? tr("Remove from favorites") : tr("Add to favorites"))
                }
                Button { showingMore = true } label: { Label(tr("More"), systemImage: "ellipsis") }.roundAction().accessibilityIdentifier("music:more")
            }
        }
        .focusSection()
    }

    /// One row of the panel; what it opens waits until the panel is away.
    private func row(_ title: String, _ does: @escaping () -> Void) -> some View {
        Button { after = does; showingMore = false } label: { TVRowLabel(title: title) }.buttonStyle(TVRowStyle())
    }

    @ViewBuilder private var more: some View {
        if let account = app.account, !model.playable.isEmpty {
            let songs = { model.playable.map { $0.card(account.server.url) } }
            row(tr("Play next")) { app.music.playNext(owner: account.key, songs()) }
            row(tr("Add to queue")) { app.music.append(owner: account.key, songs()) }
            row(tr("Add to playlist")) { picking = true }
        }
        if model.route.kind != "MusicGenre" { row(tr("Instant mix")) { Task { await model.instantMix(app: app) } } }
        if isAlbum, let artist = model.header?.albumArtists.first, !artist.id.isEmpty {
            row(tr("Go to artist")) { app.musicPage = MusicRoute(id: artist.id, name: artist.name, kind: "MusicArtist", library: model.route.library) }
        }
        if model.isPlaylist, model.canEdit { row(tr("Rename")) { newName = name; renaming = true } }
        if model.isPlaylist, model.editPhase == "unknown" { row(tr("Check the playlist")) { Task { await model.readBack(app: app) } } }
        if now.song != nil, !here { row(tr("Open the player")) { app.music.showingNowPlaying = true } }
    }

    @ViewBuilder private var content: some View {
        if model.loading && model.tracks.isEmpty && model.albums.isEmpty {
            LoadingShapes(page: .rows).frame(height: DesignTokens.settingsRow * 8)
        } else {
            switch model.listState {
            case "INACCESSIBLE": MusicNotice(text: tr("This account can't open this music."))
            case "EXPIRED": MusicNotice(text: tr("Your session has expired. Sign in again."))
            case "FAILED":
                VStack(spacing: 24) {
                    MusicNotice(text: model.error ?? tr("Couldn't load this."))
                    Button(tr("Try again")) { Task { await model.load(app: app) } }.secondaryAction()
                }.frame(maxWidth: .infinity)
            case "EMPTY": MusicNotice(text: isAlbum ? tr("No playable tracks in this album.") : tr("Nothing here yet."))
            default: lists
            }
        }
    }

    private var lists: some View {
        VStack(alignment: .leading, spacing: 32) {
            if !model.albums.isEmpty {
                VStack(alignment: .leading, spacing: Theme.headingSpacing) {
                    SectionHeader(title: tr("Albums"))
                    LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: Theme.cardSpacing, alignment: .top), count: 3), alignment: .leading, spacing: 36) {
                        ForEach(model.albums) { MusicCardLink(item: $0, library: model.route.library, dated: isArtist) }
                    }
                }
                .padding(.horizontal, 20).focusSection()
            }
            if !model.tracks.isEmpty {
                VStack(alignment: .leading, spacing: 0) {
                    if !model.albums.isEmpty { SectionHeader(title: tr("Songs")).padding(.horizontal, 20).padding(.bottom, 12) }
                    let discs = model.discs
                    if discs.count > 1 {
                        ForEach(discs, id: \.disc) { disc in
                            Text(tr("Disc {n}", ["n": disc.disc ?? 1])).look(.cardTitle).foregroundStyle(Theme.muted).padding(.horizontal, 20).padding(.vertical, 12).accessibilityAddTraits(.isHeader)
                            songs(disc.tracks.compactMap { id in model.tracks.first { $0.id == id } })
                        }
                    } else { songs(model.tracks) }
                }
                .focusSection()
            }
        }
    }

    private func songs(_ rows: [MusicItem]) -> some View {
        LazyVStack(alignment: .leading, spacing: 4) {
            ForEach(Array(rows.enumerated()), id: \.offset) { index, track in
                MusicTrackRow(item: track, number: isAlbum ? track.track.number ?? index + 1 : nil, showsArt: !isAlbum,
                              albumCredit: isAlbum ? model.header?.track.albumCredit : nil, library: model.route.library,
                              lit: now.song == track.id ? now.sounding : nil,
                              playlistActions: playlistActions(track, index: index), inAlbum: isAlbum) { model.play(app: app, from: track) }
            }
        }
    }

    private func playlistActions(_ track: MusicItem, index: Int) -> [(String, () -> Void)] {
        guard model.isPlaylist, model.canEdit, track.playlistItemID != nil else { return [] }
        var actions: [(String, () -> Void)] = []
        if index > 0 { actions.append((tr("Move up"), { Task { await model.move(app: app, track, to: index - 1) } })) }
        if index < model.tracks.count - 1 { actions.append((tr("Move down"), { Task { await model.move(app: app, track, to: index + 1) } })) }
        actions.append((tr("Remove from playlist"), { Task { await model.remove(app: app, track) } }))
        return actions
    }
}
#endif
