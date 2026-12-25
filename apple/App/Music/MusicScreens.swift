// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// A music page: a library, album, artist, genre, playlist or one song (MUS-01, MUS-02).
struct MusicRoute: Hashable {
    var id: String
    var name: String
    /// "library", "MusicAlbum", "MusicArtist", "MusicGenre", "Playlist" or "Audio".
    var kind: String
    /// The music library it was opened from, which artist and genre pages stay inside.
    var library: String?
}

extension MediaItem {
    /// Music opens in the music screens rather than the video grid or detail page. A video playlist stays where it was.
    var musicRoute: MusicRoute? {
        guard MusicItem.isMusic(type: type, collectionType: collectionType, mediaType: mediaType) else { return nil }
        if collectionType == "music" { return MusicRoute(id: id, name: name, kind: "library", library: id) }
        return MusicRoute(id: id, name: name, kind: type, library: type == "MusicGenre" ? parentId : nil)
    }
}

extension MusicItem {
    func route(library: String?) -> MusicRoute { MusicRoute(id: id, name: name, kind: type, library: library) }
    func card(_ server: URL) -> MusicCard { MusicCard(self, server: server) }
}

extension MusicSection {
    var title: String {
        switch self {
        case .albums: tr("Albums")
        // For translators: the artists albums are filed under, unlike "Artists", which also has guests on a song.
        case .albumArtists: tr("Album artists")
        case .artists: tr("Artists")
        case .songs: tr("Songs")
        case .genres: tr("Genres")
        case .playlists: tr("Playlists")
        case .favorites: tr("Favorites")
        }
    }
}

/// One paged music list, with the shared list state (READY, LOADING, EMPTY, INACCESSIBLE, EXPIRED, FAILED).
@MainActor final class MusicListModel: ObservableObject {
    @Published private(set) var items: [MusicItem] = []
    @Published private(set) var loading = false
    @Published private(set) var errorKind: String?
    @Published private(set) var status: Int?
    @Published private(set) var errorText: String?
    private var page = MusicPageState()
    private var generation = 0
    var state: String { MusicCatalog.listState(loading: loading || (!page.ended && errorKind == nil && items.isEmpty), items: items.count, errorKind: errorKind, status: status) }
    var total: Int { page.total }
    var hasMore: Bool { !page.ended && errorKind == nil }

    func reset(at offset: Int = 0) { generation += 1; items = []; page = MusicPageState(); page.offset = offset; errorKind = nil; status = nil; loading = false }

    func loadMore(app: AppModel, _ request: @escaping (Int) -> MusicRequest) async {
        guard !loading, hasMore, let account = app.account, let client = app.client else { return }
        loading = true
        let mine = generation
        defer { if mine == generation { loading = false } }
        do {
            let answer = try await client.musicPage(account: account, request: request(page.offset))
            guard mine == generation else { return }
            let known = Set(items.map(\.id))
            page.merge(ids: answer.items.map(\.id), total: answer.total)
            items += answer.items.filter { !known.contains($0.id) }
        } catch is CancellationError {
        } catch ClientError.invalidCredentials {
            errorKind = "EXPIRED"; app.expire(account)
        } catch ClientError.server(let code) {
            errorKind = "SERVER"; status = code; errorText = ClientError.server(code).localizedDescription
        } catch {
            errorKind = "NETWORK"; errorText = error.localizedDescription
        }
    }
}

/// A music library: albums, album artists, artists, songs, genres, playlists and favorites, with Shuffle all.
struct MusicLibraryView: View {
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.verticalSizeClass) private var height
    @EnvironmentObject private var app: AppModel
    let route: MusicRoute
    @SceneStorage("music.section") private var sectionName = Self.forYou
    private static let forYou = "for-you"
    @StateObject private var forYou = MusicForYouModel()
    @StateObject private var list = MusicListModel()
    @State private var sort: MusicSort = .title
    @State private var filter = MusicFilter()
    @State private var genres: [MusicItem] = []
    @State private var starts: [String: Int] = [:]
    @State private var shuffling = false
    @State private var filtering = false
    @State private var sorting = false
    #if os(tvOS)
    @Namespace private var top
    #endif

    private var section: MusicSection { MusicSection(rawValue: sectionName) ?? .albums }
    private var opensForYou: Bool { sectionName == Self.forYou }
    private var tabs: [(String, String)] { [(Self.forYou, tr("For you"))] + MusicSection.allCases.map { ($0.rawValue, $0.title) } }

    /// The alphabet down the side needs height: the largest text and a phone held sideways get it as a line instead.
    private var lettersInALine: Bool { textSize.isAccessibilitySize || height == .compact }
    private func jump(_ letter: String) {
        list.reset(at: starts[letter] ?? 0)
        Task { await list.loadMore(app: app, request) }
    }

    var body: some View {
        page
            .pageBackground()
            .task {
                guard let account = app.account, let client = app.client else { return }
                genres = (try? await client.musicPage(account: account, request: MusicCatalog.section(.genres, library: route.id, limit: 200)).items) ?? []
            }
            .onChange(of: sectionName) { sort = .title; filter = .init() }
            .task(id: request(0).parameters.merging(["section": sectionName], uniquingKeysWith: { _, new in new })) {
                starts = [:]
                list.reset()
                if opensForYou { return }
                await list.loadMore(app: app, request)
                guard section.hasLetters(sort: sort), !list.items.isEmpty,
                      let account = app.account, let client = app.client else { return }
                var counts: [Int] = []
                for letter in "ABCDEFGHIJKLMNOPQRSTUVWXYZ" {
                    guard !Task.isCancelled, let answer = try? await client.musicPage(account: account,
                        request: MusicCatalog.letterRequest(String(letter), section: section, library: route.id, filter: filter)) else { return }
                    counts.append(answer.total)
                }
                guard !Task.isCancelled else { return }
                starts = MusicCatalog.letterStarts(before: counts, total: list.total)
            }
    }

    #if os(tvOS)
    private var page: some View {
        HStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 10) {
                            // tvOS pins a navigation title over scrolled content, so the page carries its own.
                            Text(route.name).look(.rowHeading).lineLimit(1).padding(.trailing, 18).accessibilityAddTraits(.isHeader)
                            TVTabs(tabs: tabs, open: sectionName, page: top) { sectionName = $0 }
                        }
                        // The full width, so Up from the first button below finds the tabs beside the title.
                        .frame(maxWidth: .infinity, alignment: .leading).focusSection()
                        if !opensForYou { HStack(spacing: 10) {
                            if section.sorts.count > 1 { Button { sorting = true } label: { Text(sort.label) }.accessibilityLabel(tr("Sort: {order}", ["order": sort.label])) }
                            Button { filtering = true } label: { Label(filter.count == 0 ? tr("Filter") : tr("Filter ({n})", ["n": filter.count]), systemImage: "line.3.horizontal.decrease") }
                                .buttonStyle(TVChipStyle(selected: filter.count > 0))
                            shuffleButton
                        }
                        .buttonStyle(TVChipStyle())
                        .frame(maxWidth: .infinity, alignment: .leading).focusSection() }
                    }
                    .padding(.horizontal, Theme.gutter)
                    if !starts.isEmpty, lettersInALine { LetterStrip(letters: starts.keys.sorted(), jump: jump) }
                    if opensForYou { MusicForYou(model: forYou, library: route.id).padding(.top, 34).padding(.bottom, 60) }
                    else { MusicListBody(list: list, section: section, library: route.id, request: request)
                        .padding(EdgeInsets(top: 34, leading: Theme.gutter, bottom: 60, trailing: railShown ? 30 : Theme.gutter))
                        .frame(maxWidth: .infinity, alignment: .leading).focusSection() }
                }
            }
            .scrollClipDisabled()
            if railShown { LetterRail(letters: starts.keys.sorted(), jump: jump).padding(.trailing, 34).focusSection() }
        }
        .ignoresSafeArea(edges: .horizontal)
        .focusScope(top)
        .fullScreenCover(isPresented: $sorting) {
            // For translators: a button: choose the order of the titles in this list.
            TVPanel(tr("Sort")) { TVOptionList(selection: $sort, options: section.sorts.map { ($0, $0.label) }) { sorting = false } }
        }
        .fullScreenCover(isPresented: $filtering) { TVPanel(tr("Filter")) { filterRows } }
    }
    #else
    private var page: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 8) {
                        ForEach(tabs, id: \.0) { name, title in
                            Button(title) { sectionName = name }
                                .buttonStyle(MusicChipStyle(selected: name == sectionName))
                                .accessibilityAddTraits(name == sectionName ? .isSelected : [])
                        }
                    }
                }
                .scrollClipDisabled()
                if !opensForYou { WrappingRow(spacing: 8, lineSpacing: 8) {
                    if section.sorts.count > 1 {
                        Menu {
                            Picker(tr("Sort by"), selection: $sort) { ForEach(section.sorts, id: \.self) { Text($0.label).tag($0) } }
                        } label: { LibraryChip(text: sort.label, symbol: nil, opens: true) }
                            .accessibilityLabel(tr("Sort: {order}", ["order": sort.label]))
                    }
                    Button { filtering = true } label: { LibraryChip(text: filter.count == 0 ? tr("Filter") : tr("Filter ({n})", ["n": filter.count]), symbol: "line.3.horizontal.decrease", leading: true, on: filter.count > 0) }
                    shuffleButton
                    if let count { Text(count).look(.small).foregroundStyle(Theme.muted).padding(.vertical, 14) }
                }
                .buttonStyle(.plain) }
                if !starts.isEmpty, lettersInALine { LetterStrip(letters: starts.keys.sorted(), jump: jump).padding(.horizontal, -Theme.gutter) }
                if opensForYou { MusicForYou(model: forYou, library: route.id).padding(.top, 14).padding(.horizontal, -Theme.gutter) }
                else { MusicListBody(list: list, section: section, library: route.id, request: request).padding(.top, 6) }
            }
            .padding(.vertical, 8).padding(.leading, Theme.gutter).padding(.trailing, railShown ? 32 : Theme.gutter)
        }
        .overlay(alignment: .trailing) { if railShown { LetterRail(letters: starts.keys.sorted(), jump: jump) } }
        .navigationTitle(route.name)
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: $filtering) {
            NavigationStack {
                SettingsPage(title: tr("Filter")) { filterRows }
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        if filter.count > 0 { ToolbarItem(placement: .cancellationAction) { Button(tr("Clear all")) { filter = .init() } } }
                        ToolbarItem(placement: .confirmationAction) { Button(tr("Done")) { filtering = false } }
                    }
            }
            .environment(\.playingBarsHeight, 0)
        }
    }
    #endif

    #if os(iOS)
    private var count: String? {
        guard list.total > 0 else { return nil }
        let n = counted(list.total)
        switch section {
        case .albums: return trn(list.total, "{n} album", "{n} albums", ["n": n])
        case .albumArtists: return trn(list.total, "{n} album artist", "{n} album artists", ["n": n])
        case .artists: return trn(list.total, "{n} artist", "{n} artists", ["n": n])
        case .songs: return trn(list.total, "{n} song", "{n} songs", ["n": n])
        case .genres: return trn(list.total, "{n} genre", "{n} genres", ["n": n])
        case .playlists: return trn(list.total, "{n} playlist", "{n} playlists", ["n": n])
        case .favorites: return trn(list.total, "{n} favorite", "{n} favorites", ["n": n])
        }
    }
    #endif
    private var railShown: Bool { starts.count > 1 && !lettersInALine }

    private var shuffleButton: some View {
        Button { Task { await shuffleAll() } } label: {
            #if os(tvOS)
            Label(tr("Shuffle all"), systemImage: "shuffle")
            #else
            LibraryChip(text: tr("Shuffle all"), symbol: "shuffle", leading: true)
            #endif
        }
        .disabled(shuffling).accessibilityIdentifier("music:shuffle-all")
    }

    private func decadeLabel(_ year: Int) -> String {
        // For translators: a decade of music: "1990s".
        tr("{year}s", ["year": year])
    }

    #if os(tvOS)
    private var showSectionLabel: String {
        switch section {
        case .albums: tr("Show albums")
        case .albumArtists: tr("Show album artists")
        case .artists: tr("Show artists")
        case .songs: tr("Show songs")
        case .genres: tr("Show genres")
        case .playlists: tr("Show playlists")
        case .favorites: tr("Show favorites")
        }
    }
    #endif

    /// Each choice applies at once, as in a film library.
    @ViewBuilder private var filterRows: some View {
        SettingsBlock {
            SettingsToggle(tr("Favorites"), isOn: $filter.favorites)
            if !genres.isEmpty { SettingsChoice(tr("Genre"), selection: $filter.genreID, options: [(nil as String?, trIn("genre", "Any"))] + genres.map { (Optional($0.id), $0.name) }) }
            if section == .albums || section == .songs {
                // For translators: a decade of music: "1990s".
                let anyDecade = trIn("years", "Any")
                SettingsChoice(tr("Decade"), selection: $filter.decade, options: [(nil as Int?, anyDecade)]
                    + stride(from: Calendar.current.component(.year, from: Date()) / 10 * 10, through: 1900, by: -10).map { (Optional($0), decadeLabel($0)) })
            }
        }
        #if os(tvOS)
        SettingsBlock {
            Button { filtering = false } label: { TVRowLabel(title: showSectionLabel) }.buttonStyle(TVRowStyle(selected: true))
            if filter.count > 0 { SettingsButton(tr("Clear all")) { filter = .init() } }
        }
        .padding(.top, 20)
        #endif
    }

    private func request(_ start: Int) -> MusicRequest {
        MusicCatalog.browse(section, library: route.id, sort: sort, filter: filter, start: start)
    }

    private func shuffleAll() async {
        guard let account = app.account, let client = app.client else { return }
        shuffling = true
        defer { shuffling = false }
        do {
            let songs = try await client.musicPage(account: account, request: MusicCatalog.randomSongs(library: route.id)).items.filter(\.isAvailable)
            guard !songs.isEmpty else { app.music.message = tr("No songs here can play."); return }
            app.music.request(MusicPlay(owner: account.key, tracks: songs.map { $0.card(account.server.url) }, start: nil,
                                        context: "shuffle:\(route.id)", contextName: tr("Shuffle all"), shuffle: true))
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch { app.music.message = tr("Couldn't load this. Try again.") }
    }
}

#if !os(tvOS)
struct MusicChipStyle: ButtonStyle {
    var selected: Bool
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .look(.cardTitle)
            .padding(.horizontal, 10)
            .frame(minHeight: 44)
            .foregroundStyle(selected ? Theme.text : Theme.muted)
            .overlay(alignment: .bottom) { if selected { Theme.amber.frame(height: DesignTokens.chosenBar).padding(.horizontal, 10) } }
            .opacity(configuration.isPressed ? 0.7 : 1)
            .contentShape(Rectangle())
    }
}
#endif

/// The rows of a section: cards for albums, artists, genres and playlists; track rows for songs.
struct MusicListBody: View {
    @Environment(\.dynamicTypeSize) private var textSize
    @EnvironmentObject private var app: AppModel
    @ObservedObject var list: MusicListModel
    let section: MusicSection
    let library: String?
    @State private var now = MusicMark.Now()

    var body: some View {
        page.onReceive(app.music.mark.$now) { now = $0 }
    }

    private var loadingText: String {
        switch section {
        case .albums: tr("Loading albums…")
        case .albumArtists: tr("Loading album artists…")
        case .artists: tr("Loading artists…")
        case .songs: tr("Loading songs…")
        case .genres: tr("Loading genres…")
        case .playlists: tr("Loading playlists…")
        case .favorites: tr("Loading favorites…")
        }
    }

    private var emptyText: String {
        switch section {
        case .albums: tr("No albums here yet.")
        case .albumArtists: tr("No album artists here yet.")
        case .artists: tr("No artists here yet.")
        case .songs: tr("No songs here yet.")
        case .genres: tr("No genres here yet.")
        case .playlists: tr("No playlists here yet.")
        case .favorites: tr("No favorites here yet.")
        }
    }

    @ViewBuilder private var page: some View {
        switch list.state {
        case "LOADING": ProgressView(loadingText).frame(maxWidth: .infinity).padding(40)
        case "EMPTY": MusicNotice(text: emptyText)
        case "INACCESSIBLE": MusicNotice(text: tr("This account can't open this music."))
        case "EXPIRED": MusicNotice(text: tr("Your session has expired. Sign in again."))
        case "FAILED":
            VStack(spacing: 12) {
                MusicNotice(text: list.errorText ?? tr("Couldn't load this."))
                Button(tr("Try again")) { list.reset(); Task { await list.loadMore(app: app, request) } }.secondaryAction()
            }.frame(maxWidth: .infinity)
        default: rows
        }
    }

    let request: (Int) -> MusicRequest

    @ViewBuilder private var rows: some View {
        let songs = list.items.filter(\.isTrack)
        let cards = list.items.filter { !$0.isTrack }
        if !cards.isEmpty {
            LazyVGrid(columns: [GridItem(.adaptive(minimum: platformValue(tv: 260, touch: textSize.isAccessibilitySize ? 150 : 104)), spacing: Theme.cardSpacing, alignment: .top)],
                      alignment: .leading, spacing: platformValue(tv: 48, touch: 18)) {
                ForEach(cards) { item in
                    MusicCardLink(item: item, library: library)
                        .onAppear { if item.id == cards.last?.id { Task { await list.loadMore(app: app, request) } } }
                }
            }
        }
        if !songs.isEmpty {
            if !cards.isEmpty { SectionHeader(title: tr("Songs")).padding(.top, 8) }
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(Array(songs.enumerated()), id: \.element.id) { index, song in
                    MusicTrackRow(item: song, showsArt: true, library: library, lit: now.song == song.id ? now.sounding : nil) {
                        guard let account = app.account else { return }
                        let playable = songs.filter(\.isAvailable)
                        app.music.request(MusicPlay(owner: account.key, tracks: playable.map { $0.card(account.server.url) },
                                                    start: playable.firstIndex { $0.id == song.id }, context: "\(section.rawValue):\(library ?? "")", contextName: section.title))
                    }
                    .onAppear { if song.id == songs.last?.id { Task { await list.loadMore(app: app, request) } } }
                }
            }
            .padding(.leading, platformValue(tv: 0, touch: -Theme.gutter)) // a song's own row runs to the screen's edge
        }
        if list.loading, !list.items.isEmpty { ProgressView().frame(maxWidth: .infinity).padding() }
    }
}

struct MusicNotice: View {
    let text: String
    var body: some View {
        Text(text).look(.body).foregroundStyle(Theme.muted).multilineTextAlignment(.center)
            .frame(maxWidth: .infinity).padding(platformValue(tv: 60, touch: 32))
    }
}

/// Square artwork for a music item (album, artist, genre, playlist or song).
struct MusicArtwork: View {
    @EnvironmentObject private var app: AppModel
    let url: URL?
    var symbol = "music.note"
    /// The album's own name and id: without a picture the name stands on a color of its own.
    var name: String?
    var seed: String?
    var body: some View {
        Color.clear.aspectRatio(1, contentMode: .fit)
            .overlay { if url == nil, let seed { NamedTint(seed: seed, name: name, symbol: symbol) } else { ArtworkImage(url: url, placeholderSymbol: symbol) } }
            .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
    }
}

extension MusicItem {
    /// The words on a missing cover: a song's album. An artist has a round picture with no room for them.
    var printedName: String? { type == "MusicArtist" ? nil : type == "Audio" ? album ?? name : name }

    var symbol: String {
        switch type {
        case "MusicArtist": return "music.mic"
        case "MusicGenre": return "guitars"
        // Not shown: server item type.
        case "Playlist": return "music.note.list"
        case "MusicAlbum": return "square.stack"
        default: return "music.note"
        }
    }
}

struct MusicCardLink: View {
    @EnvironmentObject private var app: AppModel
    let item: MusicItem
    let library: String?
    /// On an artist's own page the year says more than the artist's name again.
    var dated = false
    var body: some View {
        let url = app.account.flatMap { item.track.imageURL(server: $0.server.url, width: 480) }
        #if os(tvOS)
        FocusedCard(spacing: 12) {
            NavigationLink(value: Route.music(item.route(library: library))) { MusicArtwork(url: url, symbol: item.symbol, name: item.printedName, seed: item.track.albumID ?? item.id) }
                .buttonStyle(.lookCard)
        } below: { caption }
        #else
        NavigationLink(value: Route.music(item.route(library: library))) {
            VStack(alignment: .leading, spacing: 6) { MusicArtwork(url: url, symbol: item.symbol, name: item.printedName, seed: item.track.albumID ?? item.id); caption }
        }
        .buttonStyle(.plain)
        #endif
    }
    /// A word wider than the cover would break in the middle; on one line it ends in dots.
    private var oneLine: Bool { item.name.split(separator: " ").contains { $0.count > platformValue(tv: 16, touch: 12) } }
    private var caption: some View {
        VStack(alignment: .leading, spacing: 2) {
            if oneLine { CardLine(item.name, .note, .semibold) } else { Text(item.name).look(.note, .semibold).lineLimit(2) }
            if let subtitle = dated ? item.productionYear.map(String.init) : item.subtitle { CardLine(subtitle, .small).foregroundStyle(Theme.muted) }
        }
        .accessibilityElement(children: .combine)
    }
}

/// One song: number or art, title, artist line and length. Unavailable songs stay readable but can't play.
struct MusicTrackRow: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dynamicTypeSize) private var textSize
    let item: MusicItem
    var number: Int?
    var showsArt = false
    var albumCredit: String? = nil
    var library: String?
    /// Set when this is the song in the player: whether it sounds.
    var lit: Bool?
    var playlistActions: [(String, () -> Void)] = []
    var inAlbum = false
    var onPick: () -> Void
    @State private var picking = false

    var body: some View {
        row
            .accessibilityIdentifier("music:track:\(item.id)")
            .lookSheet(isPresented: $picking) { PlaylistPicker(tracks: [item]).environmentObject(app) }
    }

    #if os(tvOS)
    private var row: some View {
        Button(action: onPick) { content }
            .buttonStyle(MusicRowStyle(lit: lit != nil))
            .disabled(!item.isAvailable)
            .contextMenu { menu }
            .accessibilityHint(item.isAvailable ? tr("Plays from this song") : "")
    }
    #else
    private var row: some View {
        HStack(spacing: 0) {
            Button(action: onPick) { content }
                .buttonStyle(.plain)
                .disabled(!item.isAvailable)
                .contextMenu { menu }
                .accessibilityHint(item.isAvailable ? tr("Plays from this song") : "")
            Menu { menu } label: {
                Image(systemName: "ellipsis").look(.facts).foregroundStyle(Theme.muted).frame(width: 48).frame(maxHeight: .infinity).contentShape(Rectangle())
            }
            .accessibilityLabel(tr("More for {name}", ["name": item.name]))
        }
        .padding(.leading, Theme.gutter).padding(.trailing, Theme.gutter - 16)
        .opacity(item.isAvailable ? 1 : 0.55)
        .background(lit == nil ? .clear : Theme.surface)
    }
    #endif

    private var length: String? { item.runTimeTicks.map { Format.clock(Double($0) / 10_000_000) } }

    private var content: some View {
        HStack(spacing: platformValue(tv: 24, touch: 12)) {
            if showsArt {
                MusicArtwork(url: app.account.flatMap { item.track.imageURL(server: $0.server.url, width: 160) }, seed: item.track.albumID ?? item.id)
                    .frame(width: platformValue(tv: 80, touch: 44))
                    .overlay { if let lit { ZStack { Color.black.opacity(0.55); SongBars(moving: lit).foregroundStyle(.white) }.clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous)) } }
            } else if !textSize.isAccessibilitySize || lit != nil {
                Group {
                    if let lit { SongBars(moving: lit) } else { Text(number.map(String.init) ?? "").look(.body, digits: true).foregroundStyle(.secondary) }
                }
                .frame(minWidth: platformValue(tv: 48, touch: 24), alignment: platformValue(tv: .trailing, touch: .leading))
            }
            VStack(alignment: .leading, spacing: 2) {
                Text(item.name).look(platformValue(tv: .rowHeading, touch: .body), lit == nil ? platformValue(tv: .medium, touch: nil) : .semibold).lineLimit(textSize.isAccessibilitySize ? 3 : platformValue(tv: 1, touch: 2))
                let line = [item.track.artistLine(albumCredit: albumCredit), textSize.isAccessibilitySize ? length : nil, item.isAvailable ? nil : tr("Not available")].compactMap { $0 }.joined(separator: " · ")
                if !line.isEmpty { Text(line).look(platformValue(tv: .facts, touch: .small)).foregroundStyle(.secondary).lineLimit(1) }
            }
            .multilineTextAlignment(.leading)
            Spacer(minLength: 8)
            if let length, !textSize.isAccessibilitySize { Text(length).look(.facts, digits: true).foregroundStyle(.secondary) }
        }
        .padding(.vertical, platformValue(tv: 14, touch: 8))
        .frame(minHeight: platformValue(tv: 0, touch: 52))
        .contentShape(Rectangle())
        .accessibilityElement(children: .combine)
    }

    @ViewBuilder private var menu: some View {
        if item.isAvailable, let account = app.account {
            Button(tr("Play next"), systemImage: "text.insert") { app.music.playNext(owner: account.key, [item.card(account.server.url)]) }
            Button(tr("Add to queue"), systemImage: "text.append") { app.music.append(owner: account.key, [item.card(account.server.url)]) }
            Button(tr("Add to playlist"), systemImage: "music.note.list") { picking = true }
        }
        if !inAlbum, let album = item.track.albumID {
            NavigationLink(value: Route.music(MusicRoute(id: album, name: item.album ?? tr("Album"), kind: "MusicAlbum", library: library))) {
                Label(tr("Go to album"), systemImage: "square.stack")
            }
        }
        ForEach(Array(playlistActions.enumerated()), id: \.offset) { _, action in Button(action.0, action: action.1) }
    }
}

struct MusicRowStyle: ButtonStyle {
    var lit = false
    func makeBody(configuration: Configuration) -> some View { MusicRowBody(configuration: configuration, lit: lit) }
}
struct MusicRowBody: View {
    static let focusedSecondary = Color.black.opacity(0.68)
    let configuration: ButtonStyleConfiguration
    var lit = false
    @Environment(\.isFocused) private var focused
    @Environment(\.isEnabled) private var enabled
    var body: some View {
        configuration.label
            .padding(.horizontal, platformValue(tv: 20, touch: 4))
            // Two levels, so a row's `.secondary` line follows the row: on a focused (white) row it is black at
            // 0.68, about 6:1 on white, where the system secondary label would be pale grey on white.
            .foregroundStyle(focused ? AnyShapeStyle(Color.black) : AnyShapeStyle(.primary),
                             focused ? AnyShapeStyle(Self.focusedSecondary) : AnyShapeStyle(Theme.muted))
            .opacity(enabled ? 1 : 0.55)
            .background(RoundedRectangle(cornerRadius: Theme.corner).fill(focused ? Color.white : (configuration.isPressed || lit ? Theme.surface : .clear)))
            .scaleEffect(focused ? 1.02 : 1)
            .animation(LookSettings.motion(.easeOut(duration: 0.12)), value: focused)
    }
}

// MARK: Detail pages

@MainActor final class MusicDetailModel: ObservableObject {
    @Published private(set) var header: MusicItem?
    @Published private(set) var tracks: [MusicItem] = []
    @Published private(set) var albums: [MusicItem] = []
    @Published private(set) var loading = true
    @Published private(set) var error: String?
    @Published private(set) var listState = "LOADING"
    @Published private(set) var canEdit = false
    @Published private(set) var edit: [String: Any] = [:]
    @Published var notice: String?
    @Published private(set) var busy = false
    let route: MusicRoute

    init(route: MusicRoute) { self.route = route }

    var isPlaylist: Bool { route.kind == "Playlist" }
    /// Albums and playlists download whole; an artist is a moving target with no fixed list to keep, so it has no Download (MUS-02).
    var downloadKind: OfflineCollectionKind? {
        guard Downloads.supported else { return nil }
        return route.kind == "MusicAlbum" ? .album : route.kind == "Playlist" ? .playlist : nil
    }
    var playable: [MusicItem] { tracks.filter(\.isAvailable) }
    var discs: [MusicDisc] { route.kind == "MusicAlbum" ? MusicCatalog.discs(tracks.map(\.track)) : [] }
    var editPhase: String { edit["phase"] as? String ?? "idle" }

    func load(app: AppModel) async {
        guard let account = app.account, let client = app.client else { return }
        loading = true; error = nil
        defer { loading = false }
        do {
            header = try await client.musicItems(account: account, ids: [route.id], fields: "ChildCount,ProductionYear,Genres,Overview").first
            switch route.kind {
            case "MusicAlbum":
                let rows = try await client.musicAll(account: account) { MusicCatalog.albumTracks(self.route.id, start: $0) }
                let byID = Dictionary(rows.map { ($0.id, $0) }, uniquingKeysWith: { a, _ in a })
                tracks = MusicCatalog.order(rows.map(\.track)).compactMap { byID[$0.id] }
            case "MusicArtist":
                var found = try await client.musicAll(account: account) { MusicCatalog.artist(self.route.id, role: .albumArtist, library: self.route.library, start: $0) }
                if found.isEmpty { found = try await client.musicAll(account: account) { MusicCatalog.artist(self.route.id, role: .artist, library: self.route.library, start: $0) } }
                albums = found
                tracks = try await client.musicAll(account: account) { MusicCatalog.artist(self.route.id, role: .artist, library: self.route.library, tracks: true, start: $0) }
            case "MusicGenre":
                let library = route.library ?? ""
                albums = try await client.musicAll(account: account) { MusicCatalog.genre(self.route.id, library: library, start: $0) }
                tracks = try await client.musicAll(account: account) { MusicCatalog.genre(self.route.id, library: library, tracks: true, start: $0) }
            // Not shown: server item type.
            case "Playlist":
                tracks = try await client.musicAll(account: account) { MusicCatalog.playlistItems(self.route.id, start: $0) }
                canEdit = await client.playlistCanEdit(account: account, playlist: route.id)
                reducePlaylist(["op": "loaded", "entries": tracks.compactMap(\.playlistItemID)])
                if !canEdit { reducePlaylist(["op": "read-only"]) }
            default:
                tracks = header.map { [$0] } ?? []
            }
            listState = MusicCatalog.listState(loading: false, items: tracks.count + albums.count, errorKind: nil, status: nil)
        } catch is CancellationError {
        } catch ClientError.invalidCredentials {
            listState = "EXPIRED"; app.expire(account)
        } catch ClientError.server(let code) {
            listState = MusicCatalog.listState(loading: false, items: 0, errorKind: "SERVER", status: code)
            error = ClientError.server(code).localizedDescription
        } catch {
            listState = "FAILED"; self.error = error.localizedDescription
        }
    }

    func play(app: AppModel, from track: MusicItem? = nil, shuffle: Bool = false) {
        guard let account = app.account else { return }
        let list = playable
        guard !list.isEmpty else { notice = tr("No songs here can play."); return }
        app.music.request(MusicPlay(owner: account.key, tracks: list.map { $0.card(account.server.url) },
                                    start: track.flatMap { t in list.firstIndex { $0.id == t.id && $0.playlistItemID == t.playlistItemID } },
                                    context: "\(route.kind):\(route.id)", contextName: header?.name ?? route.name, shuffle: shuffle))
    }

    func instantMix(app: AppModel) async {
        guard let account = app.account, let client = app.client else { return }
        busy = true; defer { busy = false }
        do {
            let mix = try await client.musicPage(account: account, request: MusicCatalog.instantMix(route.id)).items.filter(\.isAvailable)
            guard !mix.isEmpty else { notice = tr("The server has no mix for this yet."); return }
            app.music.request(MusicPlay(owner: account.key, tracks: mix.map { $0.card(account.server.url) }, start: nil,
                                        context: "mix:\(route.id)", contextName: tr("Instant mix of {name}", ["name": header?.name ?? route.name])))
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch { notice = tr("Couldn't load this. Try again.") }
    }

    func toggleFavorite(app: AppModel) async {
        guard let account = app.account, let client = app.client, let header else { return }
        do {
            let data = try await client.favorite(account: account, itemID: header.id, value: !header.isFavorite)
            self.header?.isFavorite = data.isFavorite
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch { notice = tr("That change didn't save. Try again.") }
    }

    // Playlist edits (MUS-09): the shared playlist reducer decides what is sent, and every edit is read back.

    private func reducePlaylist(_ event: [String: Any]) {
        guard let next = try? MusicReducers.playlist(state: edit, event: event) else { return }
        edit = next
        if let message = next["message"] as? String { notice = message }
    }

    func editPlaylist(app: AppModel, _ name: String, _ write: @escaping (Account, JellyfinClient) async -> PlaylistWrite) async {
        guard let account = app.account, let client = app.client else { return }
        reducePlaylist(["op": "submit", "edit": name])
        switch edit["effect"] as? String {
        case "send":
            let result = await write(account, client)
            switch result.outcome {
            case "ok": reducePlaylist(["op": "sent"])
            case "denied": reducePlaylist(["op": "denied"])
            case "failed": reducePlaylist(["op": "failed"])
            default: reducePlaylist(["op": "ambiguous"])
            }
            if edit["effect"] as? String == "read-back" { await readBack(app: app) }
        case "read-back": await readBack(app: app)
        default: break
        }
    }

    func readBack(app: AppModel) async {
        guard let account = app.account, let client = app.client else { return }
        app.playlistChanged(route.id, account: account)
        do {
            let rows = try await client.musicAll(account: account) { MusicCatalog.playlistItems(self.route.id, start: $0) }
            tracks = rows
            reducePlaylist(["op": "read", "entries": rows.compactMap(\.playlistItemID)])
        } catch {
            reducePlaylist(["op": "read-failed"])
        }
    }

    func remove(app: AppModel, _ track: MusicItem) async {
        guard let entry = track.playlistItemID else { return }
        await editPlaylist(app: app, "remove") { account, client in await client.removeFromPlaylist(account: account, playlist: self.route.id, entries: [entry]) }
    }

    func move(app: AppModel, _ track: MusicItem, to index: Int) async {
        guard let entry = track.playlistItemID else { return }
        await editPlaylist(app: app, "move") { account, client in await client.movePlaylistEntry(account: account, playlist: self.route.id, entry: entry, index: index) }
    }

    func rename(app: AppModel, to name: String) async {
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty, let account = app.account, let client = app.client else { return }
        guard canEdit else { notice = tr("You can't edit this playlist."); return }
        let result = await client.renamePlaylist(account: account, playlist: route.id, name: trimmed)
        switch result.outcome {
        case "ok": header?.name = trimmed; notice = tr("Renamed to {name}.", ["name": trimmed])
        case "denied": notice = tr("The server didn't allow that change.")
        case "failed": notice = tr("That change didn't save. Try again.")
        default: notice = tr("The server didn't answer, so check Playlists before trying again.")
        }
    }
}

/// The music route's destination: a library or a detail page.
struct MusicRouteView: View {
    let route: MusicRoute
    var body: some View {
        if route.kind == "library" { MusicLibraryView(route: route) } else { MusicDetailView(route: route) }
    }
}

// MARK: Add to playlist

/// Picks one of the viewer's playlists, or makes a new private one, for these songs (MUS-09).
struct PlaylistPicker: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let tracks: [MusicItem]
    @StateObject private var list = MusicListModel()
    @State private var name = ""
    @State private var sending = false
    @State private var notice: String?

    var body: some View {
        LookSheet(tr("Add to playlist")) {
            if list.state != "EMPTY" {
                SettingsBlock {
                    if list.state == "LOADING", list.items.isEmpty { ProgressView().accessibilityLabel(tr("Loading playlists…")) }
                    else if list.state == "FAILED" || list.state == "INACCESSIBLE" { SettingsNote(tr("Couldn't read your playlists. Try again.")) }
                    ForEach(list.items) { playlist in
                        SettingsButton(playlist.name) { Task { await add(to: playlist) } }.disabled(sending)
                            .onAppear { if playlist.id == list.items.last?.id { Task { await more() } } }
                    }
                }
            }
            SettingsBlock(tr("New playlist")) {
                SettingsField(tr("Name"), text: $name).accessibilityIdentifier("music:playlist-name")
                // For translators: a button: make the new playlist or collection.
                SettingsButton(tr("Create")) { Task { await create() } }
                    .disabled(name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty || sending)
                SettingsNote(notice ?? tr("Only you can see a new playlist."), warning: notice != nil).accessibilityIdentifier("music:playlist-notice")
            }
        }
        .task { if list.items.isEmpty { await more() } }
    }

    private func more() async { await list.loadMore(app: app) { MusicCatalog.section(.playlists, library: "", start: $0) } }

    private func create() async {
        guard let account = app.account, let client = app.client else { return }
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        sending = true; defer { sending = false }
        let result = await client.createPlaylist(account: account, name: trimmed, items: tracks.map(\.id))
        switch result.outcome {
        case "ok": app.music.message = tr("Created {name}.", ["name": trimmed]); dismiss()
        case "denied": notice = tr("The server didn't allow that change.")
        case "failed": notice = tr("That playlist didn't save. Try again.")
        default: notice = tr("The server didn't answer, so check Playlists before trying again.")
        }
    }

    private func add(to playlist: MusicItem) async {
        guard let account = app.account, let client = app.client else { return }
        sending = true; defer { sending = false }
        guard await client.playlistCanEdit(account: account, playlist: playlist.id) else { notice = tr("You can't edit this playlist."); return }
        let result = await client.addToPlaylist(account: account, playlist: playlist.id, items: tracks.map(\.id))
        app.playlistChanged(playlist.id, account: account)
        switch result.outcome {
        case "ok": app.music.message = tr("Added to {playlist}.", ["playlist": playlist.name]); dismiss()
        case "denied": notice = tr("The server didn't allow that change.")
        case "failed": notice = tr("That change didn't save. Try again.")
        default: notice = tr("The server didn't answer, so check Playlists before trying again.")
        }
    }
}
