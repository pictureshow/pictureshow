// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// The page of a video playlist (BROWSE-06) or a collection (BROWSE-12): all of its titles, in its own order until the viewer
/// picks another.
@MainActor final class TitleListModel: ObservableObject {
    @Published private(set) var parent: MediaItem
    @Published private(set) var items: [MediaItem] = []
    @Published private(set) var total = 0
    @Published private(set) var loading = true
    @Published private(set) var error: String?
    /// Blank is the list's own order.
    @Published private(set) var sortBy = ""
    @Published private(set) var descending = false
    /// "play" or "shuffle" while its titles are being read.
    @Published private(set) var starting: String?
    private var orderRead = false, generation = 0
    /// The page holds only a part of its list.
    private var cut = false
    private var reading: Task<Void, Never>?

    /// A playlist's orders; the first is how its owner made it.
    static var sorts: [(String, String)] {
        [
            // For translators: the order of a list: as whoever made the playlist put it.
            ("", tr("Playlist order")),
            // For translators: the order of a list: by the names of the films and shows.
            ("SortName", tr("Title")),
            ("PremiereDate", tr("Release date")),
            // Not shown: Jellyfin sort field.
            ("Runtime",
             // For translators: the order of a list: by how long each title runs.
             tr("Length")),
            ("DateCreated", tr("Date added")),
        ]
    }
    private static let page = 200, most = 2_000

    init(_ item: MediaItem) { parent = item }

    private var key: String { parent.id + ":order" }
    var isEmpty: Bool { items.isEmpty && !loading && error == nil }
    /// "21 movies · 33h 44m"; while it is still being read, the count alone.
    var facts: String? {
        guard !items.isEmpty else { return nil }
        let length = loading ? nil : Catalog.listLengthLabel(items.reduce(0) { $0 + ($1.runTimeTicks ?? 0) }).nilIfBlank
        return [Catalog.listCountLabel(items, total: total), parent.type == "Playlist" ? length : nil].compactMap { $0 }.joined(separator: " · ")
    }

    func load(app: AppModel) async {
        if !orderRead {
            orderRead = true
            if parent.type == "Playlist", let kept = app.homeLayout.libraries[key] { sortBy = kept.sortBy; descending = kept.descending }
        }
        read(app: app)
        await reading?.value
    }

    func sort(_ sortBy: String, descending: Bool, app: AppModel) {
        guard sortBy != self.sortBy || descending != self.descending else { return }
        self.sortBy = sortBy; self.descending = descending
        items = []; total = 0
        read(app: app)
        let key = key
        Task {
            await app.editHomeLayout {
                // Its own order isn't a choice to keep: it follows the playlist when its owner moves things.
                if sortBy.isEmpty { $0.libraries[key] = nil; return }
                var display = LibraryDisplay()
                display.sortBy = sortBy; display.descending = descending
                $0.libraries[key] = display
            }
        }
    }

    /// The first read fills the page as it comes; a later one replaces it whole, so no row moves under the viewer.
    private func read(app: AppModel) {
        guard let account = app.account, let client = app.client else { return }
        generation += 1
        let mine = generation, first = items.isEmpty, sortBy = sortBy, descending = descending, id = parent.id
        reading?.cancel()
        if first { loading = true }
        error = nil
        reading = Task {
            async let fresh = try? client.item(account: account, id: id)
            var found: [MediaItem] = [], count = 0
            do {
                repeat {
                    let page = try await client.browsePage(account: account, parentID: id, startIndex: count, limit: Self.page, sortBy: sortBy, descending: descending)
                    guard mine == generation, app.account == account else { return }
                    found += page.items; count += page.items.count
                    if first { items = found; total = page.totalRecordCount }
                    if page.items.isEmpty || count >= page.totalRecordCount || count >= Self.most { total = page.totalRecordCount; break }
                } while !Task.isCancelled
                guard mine == generation, !Task.isCancelled else { return }
                items = found
                loading = false
                cut = false
            } catch ClientError.invalidCredentials { app.expire(account) }
            catch {
                guard mine == generation, !Task.isCancelled else { return }
                loading = false
                if first { cut = true }
                if cut { self.error = error.localizedDescription }
            }
            if let fresh = await fresh, mine == generation { parent = fresh }
        }
    }

    func favorite(app: AppModel) async {
        let wanted = !parent.userData.isFavorite
        if await app.toggleFavorite(parent) { parent.userData.isFavorite = wanted }
    }

    /// Plays from `place` as the page shows it, or everything in a random order.
    func start(app: AppModel, from place: Int = 0, shuffled: Bool = false) async -> PlayingList? {
        guard starting == nil, let account = app.account, let client = app.client else { return nil }
        starting = shuffled ? "shuffle" : "play"
        defer { starting = nil }
        // Pressed before the whole list was read: it plays as the page shows it, so wait for the rest.
        await reading?.value
        var titles: [MediaItem], rest: ListReader?
        do {
            if cut, !(shuffled && parent.type == "BoxSet") {
                read(app: app)
                await reading?.value
                guard !cut else { problem = Self.unreachable; return nil }
            }
            if !shuffled {
                let reader = try await client.read(ListReader(Array(items.dropFirst(place))), account: account, upTo: Catalog.queueLimit)
                // Another title than the one chosen never starts in place of one the server couldn't give.
                guard !reader.failed else { problem = Self.unreachable; return nil }
                titles = reader.out; rest = reader
            } else if parent.type == "BoxSet" {
                // A collection's shows are many episodes this page hasn't read, so the server picks among all of them.
                // Not shown: Jellyfin sort field.
                titles = try await client.browsePage(account: account, parentID: parent.id, limit: 200, sortBy: "Random", recursive: true,
                                                     includeItemTypes: "Movie,Episode,Video").items
            } else { titles = items.shuffled() }
        } catch ClientError.invalidCredentials { app.expire(account); return nil }
        catch { if !(error is CancellationError) { problem = Self.unreachable }; return nil }
        titles = Catalog.listQueue(titles)
        guard app.account == account else { return nil }
        guard !titles.isEmpty else { problem = tr("Nothing here can be played."); return nil }
        return app.play(list: titles, shuffled: shuffled, name: parent.name, rest: rest)
    }
    private static var unreachable: String { tr("Couldn't reach the server to play this. Try again.") }
    @Published var problem: String?
}

struct TitleListPage: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var model: TitleListModel
    @Environment(\.dynamicTypeSize) private var textSize
    @State private var sorting = false
    /// What this page started, and where: Back lands on the title reached.
    @State private var playing: (list: PlayingList, row: Int?)?
    @AppStorage(LookSettings.backdrops) private var backdrops = true
    #if os(tvOS)
    private enum Spot: Hashable { case play, shuffle, favorite, row(Int), open(Int) }
    @FocusState private var focus: Spot?
    #else
    @Environment(\.horizontalSizeClass) private var width
    @State private var pastName = false
    @State private var reached: Int?
    #endif

    init(item: MediaItem) { _model = StateObject(wrappedValue: TitleListModel(item)) }

    var body: some View {
        ScrollViewReader { proxy in
            Group { if model.parent.type == "BoxSet" { collection } else { playlist } }
                .onChange(of: app.player == nil) { _, closed in if closed { returned(proxy) } }
        }
        .pageBackground()
        .task(id: app.catalogRevision) { await model.load(app: app) }
        .alert(tr("Couldn't start playback"), isPresented: Binding(get: { model.problem != nil }, set: { if !$0 { model.problem = nil } })) {
            Button(tr("OK")) { model.problem = nil }
        } message: { Text(model.problem ?? "") }
        #if os(tvOS)
        .fullScreenCover(isPresented: $sorting) {
            // For translators: a button: choose the order of the titles in this list.
            TVPanel(tr("Sort")) {
                TVOptionList(selection: order, options: TitleListModel.sorts.map { ($0.0, $0.1) }) { if model.sortBy.isEmpty { sorting = false } }
                if !model.sortBy.isEmpty {
                    SettingsBlock(tr("Order")) {
                        ForEach([false, true], id: \.self) { down in
                            Button { model.sort(model.sortBy, descending: down, app: app); sorting = false } label: {
                                TVRowLabel(title: directionTitle(down), trailing: .radio(model.descending == down))
                            }.buttonStyle(TVRowStyle())
                        }
                    }
                }
            }
        }
        #endif
    }

    private var order: Binding<String> {
        Binding(get: { model.sortBy }, set: { model.sort($0, descending: $0 != "" && $0 != "SortName", app: app) })
    }
    private func directionTitle(_ down: Bool) -> String {
        switch model.sortBy {
        // For translators: an order for a list, by name.
        case "SortName": return down ? tr("Z to A") : tr("A to Z")
        // Not shown: Jellyfin sort field.
        case "Runtime": return down ? tr("Longest first") : tr("Shortest first")
        default: return down ? tr("Newest first") : tr("Oldest first")
        }
    }

    private func start(row: Int? = nil, shuffled: Bool = false) {
        Task { if let list = await model.start(app: app, from: row ?? 0, shuffled: shuffled) { playing = (list, row) } }
    }

    /// From a row, on to the row of the title reached; what Play or Shuffle started returns to that button by itself.
    private func returned(_ proxy: ScrollViewProxy) {
        guard let playing else { return }
        self.playing = nil
        guard let row = playing.row, model.parent.type != "BoxSet" else { return }
        let id = playing.list.titles[playing.list.current].id
        guard let place = model.items.indices.first(where: { $0 >= row && model.items[$0].id == id }) else { return }
        #if os(tvOS)
        Task {
            proxy.scrollTo(place, anchor: .center)
            // The system puts focus back where it was first; this lands after it.
            try? await Task.sleep(for: .milliseconds(350))
            focus = .row(place)
        }
        #else
        reached = place
        if place != row { proxy.scrollTo(place, anchor: .center) }
        #endif
    }

    // MARK: The buttons

    @ViewBuilder private var playButton: some View {
        #if os(tvOS)
        // For translators: the button that starts a film or episode.
        Button { start() } label: { Label(tr("Play"), systemImage: "play.fill") }.primaryAction().focused($focus, equals: .play)
        #else
        // For translators: the button that starts a film or episode.
        Button { start() } label: { Label(tr("Play"), systemImage: "play.fill").frame(maxWidth: .infinity) }.primaryAction()
            .disabled(model.starting != nil)
        #endif
    }

    @ViewBuilder private func icons(sort: Bool) -> some View {
        let favorite = model.parent.userData.isFavorite
        #if os(tvOS)
        if !model.isEmpty {
            Button { start(shuffled: true) } label: { Label(tr("Shuffle"), systemImage: "shuffle") }.secondaryAction(captioned: true).focused($focus, equals: .shuffle)
            // For translators: a button: choose the order of the titles in this list.
            if sort { Button { sorting = true } label: { Label(tr("Sort"), systemImage: "arrow.up.arrow.down") }.secondaryAction(captioned: true) }
        }
        // For translators: the button with a heart that keeps a title among the favorites.
        Button { Task { await model.favorite(app: app) } } label: { Label(tr("Favorite"), systemImage: favorite ? "heart.fill" : "heart") }
            .secondaryAction(captioned: true).focused($focus, equals: .favorite)
            .accessibilityLabel(favorite ? tr("Remove from favorites") : tr("Add to favorites"))
        #else
        if !model.isEmpty {
            Button { start(shuffled: true) } label: { Label(tr("Shuffle"), systemImage: "shuffle") }.titleIcon()
            if sort {
                Menu {
                    // For translators: a button: choose the order of the titles in this list.
                    Picker(tr("Sort"), selection: order) { ForEach(TitleListModel.sorts, id: \.0) { Text($0.1).tag($0.0) } }
                    if !model.sortBy.isEmpty {
                        Picker(tr("Order"), selection: Binding(get: { model.descending }, set: { model.sort(model.sortBy, descending: $0, app: app) })) {
                            ForEach([false, true], id: \.self) { Text(directionTitle($0)).tag($0) }
                        }
                    }
                // For translators: a button: choose the order of the titles in this list.
                } label: { Label(TitleListModel.sorts.first { $0.0 == model.sortBy && !$0.0.isEmpty }?.1 ?? tr("Sort"), systemImage: "arrow.up.arrow.down").titleIcon() }
            }
        }
        // For translators: the button with a heart that keeps a title among the favorites.
        Button { Task { await model.favorite(app: app) } } label: { Label(tr("Favorite"), systemImage: favorite ? "heart.fill" : "heart") }.titleIcon(on: favorite)
            .accessibilityLabel(favorite ? tr("Remove from favorites") : tr("Add to favorites"))
        #endif
    }

    @ViewBuilder private var notice: some View {
        if let error = model.error {
            VStack(alignment: .leading, spacing: 16) {
                Text(error).foregroundStyle(Theme.muted)
                Button(tr("Try again")) { Task { await model.load(app: app) } }.secondaryAction()
            }
        } else if model.isEmpty {
            Text(model.parent.type == "BoxSet" ? tr("This collection is empty.") : tr("This playlist is empty.")).foregroundStyle(Theme.muted)
        } else if model.items.isEmpty {
            // A collection comes as shelves, a playlist as rows.
            LoadingShapes(page: model.parent.type == "BoxSet" ? .shelves : .rows).frame(height: DesignTokens.settingsRow * 4).padding(.horizontal, -Theme.gutter)
        }
    }

    private var facts: some View {
        Text(model.facts ?? " ").look(platformValue(tv: .body, touch: .facts)).foregroundStyle(Theme.muted)
    }

    // MARK: A playlist

    @ViewBuilder private var playlist: some View {
        #if os(tvOS)
        HStack(alignment: .top, spacing: 64) {
            VStack(alignment: .leading, spacing: 22) {
                ListPicture(parent: model.parent, items: model.items).frame(width: 340, height: 340)
                Text(model.parent.name).look(.pageName).lineLimit(3).accessibilityAddTraits(.isHeader)
                facts
                if !model.isEmpty { playButton.padding(.top, 6) }
                HStack(alignment: .top, spacing: 26) { icons(sort: true) }
                Spacer(minLength: 0)
            }
            .frame(width: 460, alignment: .leading).padding(.top, 70).padding(.leading, Theme.gutter)
            .focusSection()
            .defaultFocus($focus, model.isEmpty ? .favorite : .play, priority: .userInitiated)
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 6) {
                    ForEach(Array(model.items.enumerated()), id: \.offset) { index, item in televisionRow(index, item).id(index) }
                    notice.padding(.leading, TVRow.inset)
                }
                .padding(.vertical, 70).padding(.trailing, Theme.gutter)
            }
            .focusSection()
        }
        .ignoresSafeArea(edges: .vertical) // the margins of Home and the title pages
        #else
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                VStack(alignment: .leading, spacing: 18) {
                    HStack(spacing: 16) {
                        ListPicture(parent: model.parent, items: model.items).frame(width: width == .regular ? 180 : 112, height: width == .regular ? 180 : 112)
                        VStack(alignment: .leading, spacing: 6) {
                            Text(model.parent.name).look(.pageName).fixedSize(horizontal: false, vertical: true).accessibilityAddTraits(.isHeader)
                            facts
                        }
                    }
                    buttons(sort: true)
                }
                .padding(.bottom, 10)
                .onGeometryChange(for: Bool.self) { $0.frame(in: .scrollView).minY < -90 } action: { pastName = $0 }
                ForEach(Array(model.items.enumerated()), id: \.offset) { index, item in touchRow(index, item).id(index) }
                notice.padding(.top, 12)
            }
            .padding(.horizontal, Theme.gutter).padding(.top, 8).padding(.bottom, 40)
        }
        .navigationTitle(pastName ? model.parent.name : "")
        .navigationBarTitleDisplayMode(.inline)
        #endif
    }

    /// What a row says: a film's name over its year, an episode's show over its number and name.
    static func rowTitle(_ item: MediaItem) -> String { item.type == "Episode" ? item.seriesName?.nilIfBlank ?? item.displayEpisodeTitle : item.name }
    static func rowDetail(_ item: MediaItem) -> String? {
        if let missing = CatalogPresentation.missingLabel(item) { return missing }
        guard item.type == "Episode" else { return item.productionYear.map(String.init) }
        return [item.episodeMarker, item.seriesName?.nilIfBlank == nil ? nil : item.displayEpisodeTitle].compactMap { $0 }.joined(separator: " · ").nilIfBlank
    }

    #if os(tvOS)
    private func televisionRow(_ index: Int, _ item: MediaItem) -> some View {
        let held = focus == .row(index) || focus == .open(index)
        return HStack(spacing: 0) {
            Group {
                if item.playsInList { Button { start(row: index) } label: { televisionRowLabel(index, item, held: held) } }
                else { NavigationLink(value: item.route) { televisionRowLabel(index, item, held: held) } }
            }
            .buttonStyle(TVBareStyle()).focused($focus, equals: .row(index))
            .accessibilityLabel(commas([counted(index + 1), Self.rowTitle(item), Self.rowDetail(item)].compactMap { $0 }))
            .contextMenu { ItemActions(item: item) }
            if item.playsInList {
                // The title's own page, one step to the right.
                NavigationLink(value: item.route) { Image(systemName: "info").look(.body, .bold) }
                    .buttonStyle(TVRowIconStyle(onRow: held)).focused($focus, equals: .open(index))
                    .accessibilityLabel(tr("Open {title}", ["title": Self.rowTitle(item)]))
                    .padding(.trailing, 20)
            }
        }
        .background(RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous).fill(held ? Theme.focused : .clear))
    }

    private func televisionRowLabel(_ index: Int, _ item: MediaItem, held: Bool) -> some View {
        let quiet = held ? Theme.onFocused.opacity(0.75) : Theme.muted
        return HStack(spacing: 28) {
            Text(counted(index + 1)).look(.small, digits: true).foregroundStyle(quiet).frame(minWidth: 52, alignment: .trailing)
            WideArtworkOnly(item: item, width: 190).clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
            VStack(alignment: .leading, spacing: 2) {
                Text(Self.rowTitle(item)).look(.body, .semibold).lineLimit(1)
                if let detail = Self.rowDetail(item) { Text(detail).look(.small).foregroundStyle(quiet).lineLimit(1) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            Text(Format.runtime(item.runTimeTicks) ?? "").look(.small, digits: true).foregroundStyle(quiet)
        }
        .foregroundStyle(held ? Theme.onFocused : .white)
        .padding(.leading, 12).padding(.trailing, 24).padding(.vertical, 12)
        .contentShape(Rectangle())
    }
    #else
    @ViewBuilder private func buttons(sort: Bool) -> some View {
        if width == .regular, !textSize.isAccessibilitySize {
            // Side by side, as on a title's page.
            HStack(alignment: .top, spacing: 8) {
                if !model.isEmpty { playButton.frame(width: 200) }
                HStack(alignment: .top, spacing: 0) { icons(sort: sort) }.fixedSize(horizontal: true, vertical: false).padding(.top, -8)
            }
        } else {
            VStack(alignment: .leading, spacing: 8) {
                if !model.isEmpty { playButton }
                if textSize.isAccessibilitySize { VStack(alignment: .leading, spacing: 0) { icons(sort: sort) } }
                else { HStack(alignment: .top, spacing: 0) { icons(sort: sort) } }
            }
            .frame(maxWidth: width == .regular ? 480 : .infinity, alignment: .leading)
        }
    }

    private func touchRow(_ index: Int, _ item: MediaItem) -> some View {
        HStack(spacing: 4) {
            Button { if item.playsInList { start(row: index) } } label: {
                HStack(spacing: 12) {
                    if !textSize.isAccessibilitySize {
                        Text(counted(index + 1)).look(.note, digits: true).foregroundStyle(Theme.muted).frame(minWidth: 24, alignment: .trailing)
                    }
                    ResumeCardImage(item: item, width: 104).frame(width: 104, height: 58.5)
                        .cardMarks(item, small: true)
                        .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                    VStack(alignment: .leading, spacing: 2) {
                        Text(Self.rowTitle(item)).look(.cardTitle).lineLimit(2)
                        Text([Self.rowDetail(item), item.type == "Episode" ? nil : Format.runtime(item.runTimeTicks)].compactMap { $0 }.joined(separator: " · "))
                            .look(.small).foregroundStyle(Theme.muted).lineLimit(2)
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .padding(.vertical, 8).contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            .accessibilityHint(item.playsInList ? tr("Plays the list from here") : "")
            NavigationLink(value: item.route) { Image(systemName: "info.circle").look(.rowHeading).foregroundStyle(Theme.muted).frame(width: 44, height: 48) }
                .buttonStyle(.plain).accessibilityLabel(tr("Open {title}", ["title": Self.rowTitle(item)]))
        }
        .background(RoundedRectangle(cornerRadius: 10, style: .continuous).fill(reached == index ? Theme.surface : .clear).padding(.horizontal, -8))
        .contextMenu { ItemActions(item: item) }
    }
    #endif

    // MARK: A collection

    /// Its own picture, or its first title's with one.
    private var backdrop: URL? {
        guard backdrops, let account = app.account, let client = app.client else { return nil }
        let shown = model.parent.heroBackdrop != nil ? model.parent : model.items.first { $0.heroBackdrop != nil }
        return shown.flatMap { client.artworkURL(account: account, item: $0, kind: .backdrop, width: platformValue(tv: 1920, touch: 1280)) }
    }

    @State private var covered = 0.0

    @ViewBuilder private var collection: some View {
        #if os(tvOS)
        ScrollView {
            VStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                VStack(alignment: .leading, spacing: 18) {
                    TitleLogo(item: model.parent, fallback: model.parent.name, fit: DesignTokens.logo.within(150))
                    facts
                    if let overview = model.parent.overview?.nilIfBlank {
                        LongText(text: overview, title: model.parent.name, lines: 3).frame(maxWidth: 1000, alignment: .leading)
                    }
                    HStack(alignment: .top, spacing: 26) { if !model.isEmpty { playButton }; icons(sort: false) }
                        .padding(.top, 8).focusSection()
                        .defaultFocus($focus, model.isEmpty ? .favorite : .play, priority: .userInitiated)
                    if model.items.isEmpty { notice }
                }
                .padding(.horizontal, Theme.gutter).padding(.top, 150)
                .frame(maxWidth: .infinity, alignment: .leading)
                collectionRows
            }
            .padding(.bottom, 60)
        }
        .ignoresSafeArea(edges: .vertical) // the margins of Home and the title pages
        .onScrollGeometryChange(for: Double.self) { (min(1, max(0, Double($0.contentOffset.y) / 480)) * 20).rounded() / 20 } action: { _, up in covered = up }
        .background { PageBackdrop(url: backdrop, covered: covered).ignoresSafeArea() }
        #else
        ScrollView {
            VStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                VStack(alignment: .leading, spacing: 12) {
                    if let backdrop {
                        Color.clear.aspectRatio(width == .regular ? 16 / 7 : 16 / 10, contentMode: .fit).frame(maxWidth: .infinity, maxHeight: 460)
                            .overlay { ArtworkImage(url: backdrop, placeholderSymbol: "square.stack") }.clipped()
                            .overlay(LinearGradient(colors: [.clear, Theme.background], startPoint: .center, endPoint: .bottom))
                            .accessibilityHidden(true).ignoresSafeArea(edges: .horizontal)
                    }
                    VStack(alignment: .leading, spacing: 12) {
                        TitleLogo(item: model.parent, fallback: model.parent.name)
                        facts
                        buttons(sort: false)
                        if let overview = model.parent.overview?.nilIfBlank { LongText(text: overview, title: model.parent.name).frame(maxWidth: width == .regular ? 640 : .infinity, alignment: .leading) }
                        if model.items.isEmpty { notice }
                    }
                    .padding(.horizontal, Theme.gutter).padding(.top, backdrop == nil ? 12 : -56)
                }
                collectionRows
            }
            .padding(.bottom, 40)
        }
        .ignoresSafeArea(edges: backdrop == nil ? [] : .top)
        .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 260 } action: { _, past in pastName = past }
        .navigationTitle(pastName ? model.parent.name : "")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackgroundVisibility(pastName ? .visible : .hidden, for: .navigationBar)
        #endif
    }

    private var collectionRows: some View {
        ForEach(Catalog.collectionRows(model.items)) { row in
            Shelf(title: row.title, items: Array(row.items.prefix(20)), wide: row.id == "episodes" || row.id == "videos",
                  // For translators: the last card of a row: opens all {n} titles of this kind.
                  all: row.items.count > 20 ? (.kind(model.parent, TitleKind(id: row.id, title: row.title, types: row.types)), tr("All {n}", ["n": counted(row.items.count)])) : nil)
        }
    }
}

/// A playlist's picture: its own, or its first titles' together.
struct ListPicture: View {
    @EnvironmentObject private var app: AppModel
    let parent: MediaItem
    let items: [MediaItem]

    var body: some View {
        let own = app.account.flatMap { app.client?.artworkURL(account: $0, item: parent, kind: .poster, width: 700) }
        ArtworkImage(url: own, placeholderSymbol: own == nil && items.isEmpty ? "list.and.film" : "")
            .overlay { if own == nil { CollageArt(pictures: Catalog.playlistCollage(items), width: 700) } }
            .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous)).accessibilityHidden(true)
    }
}

#if os(tvOS)
/// The row around it draws the focus.
struct TVBareStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View { configuration.label.opacity(configuration.isPressed ? 0.8 : 1) }
}

/// A small round button at the end of a focused row.
struct TVRowIconStyle: ButtonStyle {
    let onRow: Bool
    func makeBody(configuration: Configuration) -> some View { Mark(configuration: configuration, onRow: onRow) }
    private struct Mark: View {
        let configuration: ButtonStyleConfiguration
        let onRow: Bool
        @Environment(\.isFocused) private var focused
        var body: some View {
            configuration.label.frame(width: 64, height: 64)
                .foregroundStyle(focused ? Theme.focused : Theme.onFocused)
                .background(Circle().fill(focused ? Theme.onFocused : Theme.onFocused.opacity(0.13)))
                .opacity(onRow ? 1 : 0.011)
        }
    }
}
#endif
