#if os(iOS)
// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// An album, an artist, a playlist or a genre (MUS-15): the artist's photo at the top, one big Play, a row of icons, and the
/// songs with the playing one lit.
struct MusicDetailView: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var model: MusicDetailModel
    @StateObject private var photo = MusicPhoto()
    @StateObject private var download = MusicDownloadController()
    @State private var now = MusicMark.Now()
    @State private var picking = false
    @State private var renaming = false
    @State private var removingReady = false
    @State private var newName = ""
    @State private var room = CGSize(width: 390, height: 844)
    @State private var side: CGFloat = 0
    @State private var titleHeight: CGFloat = 104
    @State private var pastName = false
    @Environment(\.horizontalSizeClass) private var width
    @Environment(\.dynamicTypeSize) private var textSize
    @AppStorage(LookSettings.backdrops) private var backdrops = true

    init(route: MusicRoute) { _model = StateObject(wrappedValue: MusicDetailModel(route: route)) }

    private var name: String { model.header?.name ?? model.route.name }
    private var isArtist: Bool { model.route.kind == "MusicArtist" }
    private var isAlbum: Bool { model.route.kind == "MusicAlbum" }
    /// This page's music is the one that plays, or waits paused.
    private var here: Bool { now.song != nil && now.context == "\(model.route.kind):\(model.route.id)" }
    /// Whose photo stands here: a playlist's first song's artist, a genre's first album's.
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
        ScrollView {
            VStack(alignment: .leading, spacing: 0) {
                head
                VStack(alignment: .leading, spacing: 14) {
                    actions.frame(maxWidth: 560, alignment: .leading)
                    notes
                }
                .padding(.horizontal, Theme.gutter).padding(.top, 14)
                content.padding(.top, 10)
            }
            .padding(.bottom, 24)
        }
        .onGeometryChange(for: CGSize.self) { $0.size } action: { room = $0 }
        .onGeometryChange(for: CGFloat.self) { max($0.safeAreaInsets.leading, $0.safeAreaInsets.trailing) } action: { side = $0 }
        .ignoresSafeArea(edges: backdrops ? .top : [])
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > max(photoHeight, titleHeight + 116) - titleHeight - 60 } action: { _, past in
            withAnimation(LookSettings.motion(.easeInOut(duration: 0.2))) { pastName = past }
        }
        .pageBackground()
        .navigationTitle(pastName ? name : "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackgroundVisibility(pastName ? .visible : .hidden, for: .navigationBar)
        .task { await model.load(app: app) }
        .task(id: face?.id) { if backdrops, let face { await photo.load(app: app, face, cover: art(face, 160)) } }
        .onReceive(app.music.mark.$now) { now = $0 }
        .lookSheet(isPresented: $picking) { PlaylistPicker(tracks: model.playable).environmentObject(app) }
        .modifier(MusicDownloadAlerts(controller: download, name: name, removingReady: removingReady))
        .alert(tr("Rename playlist"), isPresented: $renaming) {
            TextField(tr("Name"), text: $newName)
            Button(tr("Rename")) { Task { await model.rename(app: app, to: newName) } }
            Button(tr("Cancel"), role: .cancel) {}
        }
    }

    // MARK: The photo and the name

    private var low: Bool { room.height < 480 }
    /// Sideways a photo as wide as the page is a strip that cuts off heads, so it stands beside the name.
    private var sideways: Bool { width == .regular && !low && room.width > room.height }
    private var photoHeight: CGFloat {
        if !backdrops { return 0 }
        if low { return 230 }
        // An iPad upright has the height for the whole photo.
        if width == .regular, !sideways { return min(640, room.width * 0.58) }
        return min(460, max(270, room.height * 0.42))
    }

    private var head: some View {
        title
            .onGeometryChange(for: CGFloat.self) { $0.size.height } action: { titleHeight = $0 }
            .frame(maxWidth: sideways ? room.width * 0.5 : .infinity, alignment: .leading)
            .padding(.horizontal, Theme.gutter).padding(.top, backdrops ? 116 : 12)
            .frame(maxWidth: .infinity, minHeight: photoHeight, alignment: .bottomLeading)
            .background(alignment: .topTrailing) {
                if backdrops {
                    MusicStage(photo: photo)
                        .overlay { shade }
                        .frame(width: sideways ? room.width * 0.68 : nil, height: sideways ? photoHeight + 110 : nil)
                        .padding(.horizontal, sideways ? 0 : -side)
                        // Pulled down, the photo grows instead of leaving the page's ground above it.
                        .visualEffect { view, box in
                            let pull = max(0, box.frame(in: .scrollView).minY)
                            return view.scaleEffect(1 + pull / max(1, box.size.height), anchor: .bottom)
                        }
                }
            }
            .zIndex(-1)
    }

    /// The bar's shade at the top, and the page's own ground up past however tall the name stands.
    private var shade: some View {
        ZStack {
            LinearGradient(stops: [.init(color: Theme.background.opacity(0.45), location: 0), .init(color: .clear, location: 0.32)], startPoint: .top, endPoint: .bottom)
            GeometryReader { box in
                let tall = max(1, box.size.height), top = max(0.1, (tall - titleHeight - 96 - (sideways ? 110 : 0)) / tall)
                LinearGradient(stops: [.init(color: .clear, location: top), .init(color: Theme.background.opacity(0.78), location: top + (1 - top) * 0.42),
                                       .init(color: Theme.background, location: 1)], startPoint: .top, endPoint: .bottom)
            }
            if sideways {
                LinearGradient(stops: [.init(color: Theme.background, location: 0), .init(color: .clear, location: 0.45)], startPoint: .leading, endPoint: .trailing)
            }
        }
    }

    private var title: some View {
        let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(alignment: .bottom, spacing: 14))
        return layout {
            cover
            VStack(alignment: .leading, spacing: 3) {
                Text(name).look(isArtist && photo.picture?.soft == false ? .title : .pageName).lineLimit(4).minimumScaleFactor(0.7)
                    .fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                if isAlbum, let artist = model.header?.subtitle?.nilIfBlank {
                    if let id = model.header?.albumArtists.first?.id.nilIfBlank {
                        NavigationLink(value: Route.music(MusicRoute(id: id, name: artist, kind: "MusicArtist", library: model.route.library))) {
                            Text(artist).look(.button).multilineTextAlignment(.leading).frame(minHeight: 28).contentShape(Rectangle())
                        }
                        .buttonStyle(.plain).accessibilityHint(tr("Opens the artist"))
                    } else { Text(artist).look(.button) }
                }
                Text(facts ?? " ").look(.facts).foregroundStyle(Theme.muted)
            }
        }
    }

    @ViewBuilder private var cover: some View {
        // An artist's photo is their picture; without one they get the round one their card has.
        if !isArtist && model.route.kind != "MusicGenre" {
            MusicArtwork(url: art(model.header, 480), symbol: model.header?.symbol ?? "music.note", name: name, seed: model.header == nil ? nil : model.route.id)
                .frame(width: low ? 92 : width == .regular ? 168 : 112).shadow(color: .black.opacity(0.35), radius: 12, y: 6)
        } else if isArtist, photo.picture?.soft == true || !backdrops {
            MusicArtwork(url: art(model.header, 480), symbol: "music.mic", seed: model.header == nil ? nil : model.route.id).frame(width: 112).clipShape(Circle())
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

    // MARK: The buttons

    private var playLabel: String {
        if !here { return tr("Play") }
        if now.sounding { return tr("Pause") }
        // For translators: the button that plays this album on from where it was paused.
        if now.underway { return tr("Continue") }
        return tr("Play")
    }

    @ViewBuilder private var actions: some View {
        let none = model.playable.isEmpty
        VStack(alignment: .leading, spacing: 10) {
            Button { if here { app.music.toggle() } else { model.play(app: app) } } label: {
                Label(playLabel, systemImage: here && now.sounding ? "pause.fill" : "play.fill").frame(maxWidth: .infinity)
            }
            .primaryAction().disabled(none && !here).accessibilityIdentifier("music:play")
            let layout = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 0)) : AnyLayout(HStackLayout(alignment: .top, spacing: 0))
            layout {
                Button { model.play(app: app, shuffle: true) } label: { Label(tr("Shuffle"), systemImage: "shuffle") }.titleIcon().disabled(model.playable.count < 2)
                if model.route.kind != "MusicGenre" {
                    let loved = model.header?.isFavorite == true
                    // For translators: the button with a heart that keeps a title among the favorites.
                    Button { Task { await model.toggleFavorite(app: app) } } label: { Label(tr("Favorite"), systemImage: loved ? "heart.fill" : "heart") }
                        .titleIcon(on: loved).disabled(model.header == nil).accessibilityLabel(loved ? tr("Remove from favorites") : tr("Add to favorites"))
                }
                if model.downloadKind != nil { MusicDownloadIcon(downloads: app.downloads, model: model, controller: download, removingReady: $removingReady) }
                else {
                    // For translators: short for "Instant mix", songs like this one that the server picks. Under an icon.
                    Button { Task { await model.instantMix(app: app) } } label: { Label(tr("Mix"), systemImage: "wand.and.stars") }.titleIcon().disabled(model.busy).accessibilityLabel(tr("Instant mix"))
                }
                Menu { more } label: { Label(tr("More"), systemImage: "ellipsis").titleIcon() }.accessibilityIdentifier("music:more")
            }
        }
    }

    @ViewBuilder private var more: some View {
        if let account = app.account, !model.playable.isEmpty {
            let songs = { model.playable.map { $0.card(account.server.url) } }
            Button(tr("Play next"), systemImage: "text.insert") { app.music.playNext(owner: account.key, songs()) }
            Button(tr("Add to queue"), systemImage: "text.append") { app.music.append(owner: account.key, songs()) }
            Button(tr("Add to playlist"), systemImage: "music.note.list") { picking = true }
        }
        if model.downloadKind != nil { Button(tr("Instant mix"), systemImage: "wand.and.stars") { Task { await model.instantMix(app: app) } } }
        if model.isPlaylist, model.canEdit { Button(tr("Rename"), systemImage: "pencil") { newName = name; renaming = true } }
        if model.downloadKind != nil { Button(tr("Open Downloads"), systemImage: "arrow.down.circle") { app.showingDownloads = true } }
    }

    @ViewBuilder private var notes: some View {
        if let kind = model.downloadKind { MusicDownloadStatusLine(downloads: app.downloads, collectionID: model.route.id, kind: kind) }
        if let notice = model.notice { Text(notice).look(.body).foregroundStyle(Theme.muted).accessibilityIdentifier("music:notice") }
        if model.isPlaylist, model.editPhase == "unknown" {
            Button(tr("Check the playlist")) { Task { await model.readBack(app: app) } }.secondaryAction()
        }
    }

    // MARK: The songs

    @ViewBuilder private var content: some View {
        if model.loading && model.tracks.isEmpty && model.albums.isEmpty {
            LoadingShapes(page: .rows).frame(height: DesignTokens.settingsRow * 5)
        } else {
            switch model.listState {
            case "INACCESSIBLE": MusicNotice(text: tr("This account can't open this music."))
            case "EXPIRED": MusicNotice(text: tr("Your session has expired. Sign in again."))
            case "FAILED":
                VStack(spacing: 12) {
                    MusicNotice(text: model.error ?? tr("Couldn't load this."))
                    Button(tr("Try again")) { Task { await model.load(app: app) } }.secondaryAction()
                }.frame(maxWidth: .infinity)
            case "EMPTY": MusicNotice(text: isAlbum ? tr("No playable tracks in this album.") : tr("Nothing here yet."))
            default: lists
            }
        }
    }

    @ViewBuilder private var lists: some View {
        if !model.albums.isEmpty {
            VStack(alignment: .leading, spacing: Theme.headingSpacing) {
                SectionHeader(title: tr("Albums"))
                LazyVGrid(columns: [GridItem(.adaptive(minimum: textSize.isAccessibilitySize ? 150 : 104), spacing: Theme.cardSpacing, alignment: .top)],
                          alignment: .leading, spacing: 16) {
                    ForEach(model.albums) { MusicCardLink(item: $0, library: model.route.library, dated: isArtist) }
                }
            }
            .padding(.horizontal, Theme.gutter).padding(.bottom, 24)
        }
        if !model.tracks.isEmpty {
            if !model.albums.isEmpty { SectionHeader(title: tr("Songs")).padding(.horizontal, Theme.gutter).padding(.bottom, 4) }
            let discs = model.discs
            if discs.count > 1 {
                ForEach(discs, id: \.disc) { disc in
                    Text(tr("Disc {n}", ["n": disc.disc ?? 1])).look(.cardTitle).foregroundStyle(Theme.muted)
                        .padding(.horizontal, Theme.gutter).padding(.top, 16).padding(.bottom, 4).accessibilityAddTraits(.isHeader)
                    songs(disc.tracks.compactMap { id in model.tracks.first { $0.id == id } })
                }
            } else { songs(model.tracks) }
        }
    }

    private func songs(_ rows: [MusicItem]) -> some View {
        LazyVStack(alignment: .leading, spacing: 0) {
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

/// The page's download, in the Downloads screen's words: "Downloaded · 12 tracks · 410 MB", or how far it has got.
private struct MusicDownloadStatusLine: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var downloads: Downloads
    let collectionID: String
    let kind: OfflineCollectionKind

    var body: some View {
        if let account = app.account,
           let status = MusicDownloadWords.status(downloads.manifest(account), collectionID: collectionID,
                                                  progress: { downloads.progress(account, $0) }, networkUp: downloads.networkUp) {
            VStack(alignment: .leading, spacing: 6) {
                Label(status.text, systemImage: status.ready ? "checkmark.circle.fill" : status.error ? "exclamationmark.circle" : "arrow.down.circle")
                    .look(.facts).foregroundStyle(status.error ? Color.red : Theme.muted)
                if let fraction = status.fraction { ProgressView(value: fraction) }
            }
            .accessibilityElement(children: .combine)
            .accessibilityIdentifier("music:download-status")
        }
    }
}

/// Download, how it goes, and with everything saved the way to remove it (MUS-02).
private struct MusicDownloadIcon: View {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var downloads: Downloads
    @ObservedObject var model: MusicDetailModel
    @ObservedObject var controller: MusicDownloadController
    @Binding var removingReady: Bool

    private func label(for status: MusicDownloadStatus?) -> String {
        if let status {
            if status.ready { return tr("Downloaded") }
            // For translators: under an icon that stops a download that is still running.
            return tr("Stop")
        }
        return controller.ask == .checking ? tr("Checking…") : tr("Download")
    }

    var body: some View {
        if let account = app.account, let kind = model.downloadKind {
            let name = model.header?.name ?? model.route.name
            let status = MusicDownloadWords.status(downloads.manifest(account), collectionID: model.route.id)
            Button {
                if let status {
                    removingReady = status.ready
                    controller.askRemove(id: model.route.id, name: name, ready: status.ready)
                }
                else {
                    controller.request(downloads: downloads, account: account, kind: kind, id: model.route.id, name: name,
                                       artist: model.isPlaylist ? nil : model.header?.subtitle, order: model.playable.map(\.id))
                }
            } label: {
                Label(label(for: status),
                      systemImage: status.map { $0.ready ? "checkmark" : "xmark" } ?? "arrow.down.to.line")
            }
            .titleIcon(on: status?.ready == true)
            .disabled(status == nil && (model.playable.isEmpty || model.loading || model.busy || controller.ask == .checking))
            .accessibilityLabel(status.map { $0.ready ? tr("Downloaded. Remove download") : tr("Stop download") } ?? tr("Download"))
            .accessibilityIdentifier("music:download")
        }
    }
}

/// The page's download questions. Cancel comes first in each.
private struct MusicDownloadAlerts: ViewModifier {
    @EnvironmentObject private var app: AppModel
    @ObservedObject var controller: MusicDownloadController
    let name: String
    let removingReady: Bool

    private var shown: Binding<Bool> {
        Binding(get: { if case .checking = controller.ask { return false }; return controller.ask != nil },
                set: { if !$0, controller.ask != .checking { controller.ask = nil } })
    }

    func body(content: Content) -> some View {
        content.alert(title, isPresented: shown) {
            switch controller.ask {
            case .confirm(_, let wanted):
                Button(tr("Cancel"), role: .cancel) { controller.ask = nil }
                Button(tr("Download")) { if let account = app.account { controller.start(downloads: app.downloads, account: account, wanted: wanted) } }
            case .remove(_, let confirm):
                Button(tr("Cancel"), role: .cancel) { controller.ask = nil }
                Button(confirm, role: .destructive) {
                    controller.ask = nil
                    if let account = app.account, let id = controller.collectionID { app.downloads.deleteCollection(account, id) }
                }
            default:
                Button(tr("OK"), role: .cancel) { controller.ask = nil }
            }
        } message: {
            switch controller.ask {
            case .confirm(let text, _), .notice(let text), .remove(let text, _): Text(text)
            default: EmptyView()
            }
        }
    }

    private var title: String {
        switch controller.ask {
        case .confirm: tr("Download {name}?", ["name": name])
        case .remove: removingReady ? tr("Remove download?") : tr("Stop download?")
        default: name
        }
    }
}
#endif
