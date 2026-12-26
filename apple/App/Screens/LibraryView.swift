// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import Combine
import PictureshowCore

/// The Libraries tab: every library the viewer can see.
struct LibrariesView: View {
    @EnvironmentObject private var app: AppModel
    @State private var outOfReach = false
    @StateObject private var reach = PageReach()
    private var reachNotice: HomeNotice? { outOfReach ? reach.notice(app, hasContent: libraries.value?.isEmpty == false) : nil }
    @State private var retry = HomeReachRetry()
    @Environment(\.dynamicTypeSize) private var textSize
    @Environment(\.scenePhase) private var scenePhase
    #if os(tvOS)
    @FocusState private var focusedLibrary: String?
    @State private var savedLibrary: String?
    #endif
    @StateObject private var libraries = Loader<[MediaItem]>()
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    /// A tablet has room for big cards.
    private var roomy: Bool { width == .regular }
    #else
    private let roomy = true
    #endif

    var body: some View {
        VStack(spacing: 0) {
            if let message = problem {
                PageRetryNotice(message: message, downloads: reachNotice?.watchDownloads == true,
                                reading: libraries.reading) { Task { await reload(retrying: true) } }
            }
            switch libraries.phase {
            case .loading: LoadingShapes(page: .wide)
            case .failed: EmptyView()
            case .loaded(let items):
                ScrollView {
                    #if os(tvOS)
                    // tvOS pins a navigation title while the page scrolls under it, so the TV title is content.
                    // For translators: a tab at the foot of the phone's screen: the film, show and music libraries. As short as you can.
                    Text(tr("Libraries")).look(.pageName).accessibilityAddTraits(.isHeader)
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Theme.gutter)
                    #endif
                    SyncStayBanner(sync: app.syncPlay).padding(.top, 12)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: platformValue(tv: 420, touch: textSize.isAccessibilitySize ? 300 : roomy ? 240 : 160)), spacing: Theme.cardSpacing)], spacing: platformValue(tv: 56, touch: 16)) {
                        // LIVE-01: Live TV is its own card; a server view typed livetv isn't repeated as a library.
                        if app.liveTVOffered { LiveTVTile(width: nil) }
                        ForEach(items.filter { !$0.isLiveTvLibrary }) { library in
                            LibraryTile(library: library, width: nil)
                                #if os(tvOS)
                                .focused($focusedLibrary, equals: library.id)
                                #endif
                        }
                        #if os(iOS)
                        DownloadsTile(downloads: app.downloads)
                        #endif
                    }
                    .padding(Theme.gutter)
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .pageBackground()
        #if os(tvOS)
        .onChange(of: focusedLibrary) { _, id in if let id { savedLibrary = id } }
        .onChange(of: problem) { old, new in
            if old != nil, new == nil, let items = libraries.value {
                focusedLibrary = items.first(where: { $0.id == savedLibrary })?.id ?? items.first(where: { !$0.isLiveTvLibrary })?.id
            }
        }
        #endif
        #if os(iOS)
        // For translators: a tab at the foot of the phone's screen: the film, show and music libraries. As short as you can.
        .navigationTitle(tr("Libraries"))
        .navigationDestination(isPresented: $app.showingDownloads) { DownloadsView().modifier(MiniPlayerClearance()) }
        #endif
        .task(id: app.catalogRevision) { await reload() }
        .task(id: outOfReach) {
            guard outOfReach, let account = app.account, let client = app.client else { return reach.forget() }
            _ = await reach.look(app, account, client)
        }
        .task(id: [scenePhase == .active, outOfReach, app.player == nil, app.editingHome, app.showsScreensaver]) {
            guard let account = app.account, let client = app.client else { return }
            try? await retry.run(inFront: scenePhase == .active && app.player == nil && !app.editingHome && !app.showsScreensaver,
                                 unreachable: outOfReach) {
                await reach.look(app, account, client)
            } retry: {
                guard !libraries.reading, !app.editingHome, app.account == account else { return }
                await Task { await reload(retrying: true) }.value
            }
        }
        .refreshable { await reload() }
        #if os(iOS)
        .onReceive(app.downloads.networkChanges.debounce(for: .milliseconds(300), scheduler: RunLoop.main)) { Task { await reload() } }
        #endif
    }

    private var problem: String? {
        if let text = reachNotice?.text { return text }
        if case .failed(let message) = libraries.phase { return message }
        return nil
    }

    private func reload(retrying: Bool = false) async {
        guard !app.editingHome, !retrying || !libraries.reading else { return }
        await libraries.load(app: app, discardFailedValue: true, preserveError: problem != nil) { account, client in
            do {
                let fresh = try await client.views(account: account)
                try Task.checkCancellation()
                guard app.account == account else { throw CancellationError() }
                outOfReach = false
                return fresh
            } catch ClientError.network {
                guard app.account == account, !Task.isCancelled else { throw CancellationError() }
                let previous = libraries.value ?? []
                outOfReach = true
                if previous.isEmpty { throw ClientError.network }
                return previous
            } catch {
                if app.account == account && !Task.isCancelled { outOfReach = false }
                throw error
            }
        }
    }
}

/// A library's grid with sort and filter, paging in as the viewer scrolls.
@MainActor final class LibraryGridModel: ObservableObject {
    @Published var query: LibraryQuery
    @Published private(set) var items: [MediaItem] = []
    @Published private(set) var total: Int?
    @Published private(set) var loading = false
    @Published private(set) var error: String?
    @Published private(set) var genres: [String] = []
    @Published var ratings: [String] = []
    @Published private(set) var tags: [String] = []
    @Published private(set) var audio: [FilterLanguage] = []
    @Published private(set) var subtitles: [FilterLanguage] = []
    @Published var years: [Int] = []
    @Published var names: [String] = []
    @Published var letters: [String] = []
    @Published var offset = 0
    private var generation = 0

    /// The page is this one genre: it holds through Clear, and isn't counted as a filter the viewer set.
    let fixedGenre: String?

    init(library: MediaItem, genre: String? = nil, kind: TitleKind? = nil) {
        fixedGenre = genre
        key = kind.map { library.id + ":" + $0.id } ?? (genre == nil ? library.id : library.id + ":genre")
        query = LibraryQuery(parentID: library.id, collectionType: library.collectionType ?? (library.type == "BoxSet" ? "boxsetitems" : nil))
        query.facets.genre = genre
        query.types = kind?.types
    }

    /// Under which the account keeps how this page is sorted, on every device. All genres of a library share one.
    let key: String
    /// The order the account has, once it was read. Nil before.
    private var kept: Order?
    private struct Order: Equatable { let sort: LibraryQuery.Sort, descending: Bool }
    private var order: Order {
        get { Order(sort: query.sort, descending: query.descending) }
        set { query.sort = newValue.sort; query.descending = newValue.descending }
    }
    private static func order(_ saved: LibraryDisplay?) -> Order? {
        saved.flatMap { display in LibraryQuery.Sort(rawValue: display.sortBy).map { Order(sort: $0, descending: display.descending) } }
    }
    /// What was asked for last, so a query the page itself set isn't read twice.
    private(set) var asked: LibraryQuery?

    /// A page's titles in the order the account keeps for it, for a page that isn't open.
    static func saved(_ library: MediaItem, in layout: HomePreferences) -> LibraryQuery {
        let model = LibraryGridModel(library: library)
        if let order = order(layout.libraries[model.key]) { model.order = order }
        return model.query
    }

    private var readingOrder = false
    /// Once, before the first titles: the order the account keeps, unless the viewer was quicker.
    private func readOrder(app: AppModel) async {
        let first = order, mine = generation
        // The viewer sorted or filtered before the answer came: theirs stands.
        if readingOrder { kept = Self.order(app.homeLayout.libraries[key]) ?? Order(sort: .name, descending: false); return }
        readingOrder = true
        func take() { if let saved = Self.order(app.homeLayout.libraries[key]) { order = saved; asked = query } }
        take()
        if let account = app.account, let client = app.client { await app.loadHomeLayout(account: account, client: client) }
        guard mine == generation else { return }
        take()
        kept = order
        // An order this device kept for itself, from before the account did.
        let old = UserDefaults.standard, sortKey = "librarySort.\(key)", directionKey = "librarySortDescending.\(key)"
        if app.homeLayout.libraries[key] == nil, order == first, let sort = old.string(forKey: sortKey).flatMap(LibraryQuery.Sort.init) {
            order = Order(sort: sort, descending: old.bool(forKey: directionKey)); asked = query
        }
        old.removeObject(forKey: sortKey); old.removeObject(forKey: directionKey)
    }

    private func keepOrder(app: AppModel) {
        guard let kept, kept != order else { return }
        self.kept = order
        let order = order, key = key
        Task {
            await app.editHomeLayout {
                var display = $0.libraries[key] ?? .init()
                display.sortBy = order.sort.rawValue; display.descending = order.descending
                $0.libraries[key] = display
            }
        }
    }

    /// Every narrowing the viewer chose, as (key, words) for the row that takes them off again.
    var filterLabels: [(String, String)] {
        query.facets.constraintKeys.filter { fixedGenre == nil || $0 != "genre" }.map { ($0, query.facets.constraintLabel($0)) }
    }
    var filterCount: Int { filterLabels.count }
    func removeFilter(_ key: String) { query.facets = query.facets.withoutConstraint(key) }
    func clearFilters() {
        var clean = query
        clean.facets = .init()
        clean.facets.genre = fixedGenre
        if clean != query { query = clean }
    }

    var hasMore: Bool { total.map { offset + items.count < $0 } ?? true }

    func reset(app: AppModel, at index: Int? = nil) async {
        loading = false
        offset = index ?? 0
        if index == nil { names = []; letters = [] }
        generation += 1
        items = []; total = nil; error = nil
        let mine = generation
        if kept == nil {
            loading = true
            await readOrder(app: app)
            // The viewer sorted or filtered meanwhile, and that asks for the titles itself.
            guard mine == generation else { return }
            loading = false
        }
        asked = query
        keepOrder(app: app)
        await loadMore(app: app)
        if mine == generation, index == nil, query.sort == .name, (total ?? 0) >= 30,
           let account = app.account, let client = app.client,
           let found = try? await client.letterIndex(account: account, query: query), mine == generation {
            names = found
            letters = Catalog.letterJump(sortNames: found, letter: "").available
        }
    }

    func loadMore(app: AppModel) async {
        guard !loading, hasMore, let account = app.account, let client = app.client else { return }
        loading = true
        let mine = generation
        defer { if mine == generation { loading = false } }
        do {
            let page = try await client.libraryPage(account: account, query: query, startIndex: offset + items.count, limit: 100)
            guard mine == generation else { return }
            items += page.items
            total = page.totalRecordCount
        } catch ClientError.invalidCredentials {
            app.expire(account)
        } catch is CancellationError {
        } catch {
            if mine == generation { self.error = error.localizedDescription; total = offset + items.count }
        }
    }

    func loadGenres(app: AppModel) async {
        guard genres.isEmpty, let account = app.account, let client = app.client else { return }
        genres = (try? await client.genres(account: account, parentID: query.parentID)) ?? []
        guard let data = try? await client.catalogMetadata(account: account, kind: "facets", parentID: query.parentID),
              let facets = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else { return }
        // Not shown: Jellyfin JSON field names.
        years = (facets["Years"] as? [Int] ?? []).sorted(by: >)
        ratings = facets["OfficialRatings"] as? [String] ?? []
        // Not shown: Jellyfin JSON field name.
        tags = (facets["Tags"] as? [String] ?? []).sorted { $0.localizedStandardCompare($1) == .orderedAscending }
        let spoken = await client.filterLanguages(account: account, parentID: query.parentID, collectionType: query.collectionType)
        audio = LanguageFacet.languages(spoken.audio, label: PlaybackTrackLabels.language)
        subtitles = LanguageFacet.languages(spoken.subtitles, label: PlaybackTrackLabels.language)
    }
}

/// How a library shows its titles.
enum LibraryLook: String, CaseIterable {
    case posters, wide, list
    var title: String {
        switch self {
        // For translators: how a library is drawn: as film posters, as wide pictures or as a list of names.
        case .posters: return tr("Posters")
        case .wide: return tr("Wide pictures")
        // For translators: how a library is drawn: a list of names rather than pictures.
        case .list: return tr("List")
        }
    }
    var symbol: String {
        switch self { case .posters: return "square.grid.2x2"; case .wide: return "rectangle.grid.1x2"; case .list: return "list.bullet" }
    }
}

struct LibraryView: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dynamicTypeSize) private var textSize
    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    @Environment(\.verticalSizeClass) private var height
    /// Room for the tabs and the controls on one line: iPad, and a phone held sideways.
    private var oneLine: Bool { !textSize.isAccessibilitySize && (width == .regular || height == .compact) }
    #endif
    let library: MediaItem
    /// Set when this page is one genre of the library: its own page, with no tabs.
    var genre: String?
    /// Apple TV: this library is a place in the side bar, whose button already says its name.
    var atRoot = false
    /// Set when this page is all of one kind in a collection.
    var kind: TitleKind?
    @StateObject private var model: LibraryGridModel

    @State private var chosen: Catalog.LibraryTab?
    @State private var collections: [MediaItem] = []
    @State private var picks: [HomeRow]?
    @State private var filtering = false
    @State private var sorting = false
    @State private var viewing = false
    #if os(tvOS)
    /// The title the remote stands on (BROWSE-07).
    @FocusState private var standing: String?
    @State private var pastControls = false
    #endif
    private var display: LibraryDisplay { app.homeLayout.libraries[model.key] ?? .init() }
    private var look: LibraryLook { display.list ? .list : display.wide ? .wide : .posters }
    private var chosenLook: Binding<LibraryLook> {
        Binding(get: { look }, set: { next in draw { $0.list = next == .list; if next != .list { $0.wide = next == .wide } } })
    }
    private var chosenSize: Binding<LibraryDisplay.PosterSize> {
        Binding(get: { display.size }, set: { next in draw { $0.size = next } })
    }
    /// Each library keeps its own, on every device of this viewer.
    private func draw(_ change: @escaping (inout LibraryDisplay) -> Void) {
        let query = model.query, key = model.key
        Task {
            await app.editHomeLayout {
                var display = $0.libraries[key] ?? .init()
                if $0.libraries[key] == nil { display.sortBy = query.sort.rawValue; display.descending = query.descending }
                change(&display)
                $0.libraries[key] = display
            }
        }
    }
    @AppStorage(LookSettings.libraryOpens) private var opens = LookSettings.LibraryOpens.recommended

    init(library: MediaItem, genre: String? = nil, atRoot: Bool = false, kind: TitleKind? = nil) {
        self.library = library
        self.genre = genre
        self.atRoot = atRoot
        self.kind = kind
        _model = StateObject(wrappedValue: LibraryGridModel(library: library, genre: genre, kind: kind))
    }

    private var tabs: [Catalog.LibraryTab] {
        genre != nil || kind != nil ? [] : Catalog.libraryTabs(collectionType: library.collectionType, collections: collections.count, genres: model.genres.count)
    }
    private var tab: Catalog.LibraryTab {
        if let chosen, tabs.contains(chosen) { return chosen }
        guard let first = tabs.first else { return .library }
        switch opens {
        case .recommended: return first
        case .all: return .library
        case .lastUsed: return UserDefaults.standard.string(forKey: lastTab).flatMap(Catalog.LibraryTab.init(rawValue:)).flatMap { tabs.contains($0) ? $0 : nil } ?? first
        }
    }
    private var lastTab: String { "libraryTab.\(library.id)" }
    private func choose(_ tab: Catalog.LibraryTab) {
        chosen = tab
        UserDefaults.standard.set(tab.rawValue, forKey: lastTab)
    }

    private var title: String { genre ?? kind?.title ?? library.name }
    private var wide: Bool { look == .wide || (look == .posters && (["homevideos", "musicvideos"].contains(library.collectionType ?? "") || ["episodes", "videos"].contains(kind?.id ?? ""))) }
    private var canShuffle: Bool { kind == nil && Catalog.collectionPlayScope(type: library.type, collectionType: library.collectionType) != nil }
    /// BROWSE-13.
    private var surprises: Bool { ["movies", "tvshows"].contains(library.collectionType ?? "") && (model.total ?? 0) > 1 }
    private var railShown: Bool {
        tab == .library && Catalog.letterRailShown(sortBy: model.query.sort.rawValue, available: model.letters, total: model.total)
    }
    private var count: String? {
        guard let total = model.total else { return nil }
        switch library.collectionType {
        case "movies": return trn(total, "{n} movie", "{n} movies", ["n": counted(total)])
        case "tvshows": return trn(total, "{n} show", "{n} shows", ["n": counted(total)])
        // For translators: counts films and shows.
        default: return trn(total, "{n} title", "{n} titles", ["n": counted(total)])
        }
    }

    private func tabTitle(_ tab: Catalog.LibraryTab) -> String {
        switch tab {
        case .recommended: return tr("Recommended")
        // For translators: a tab with every title of a library, beside Recommended, Collections and Genres.
        case .library: return trIn("titles", "All")
        case .collections: return tr("Collections")
        case .genres: return tr("Genres")
        }
    }

    private func sizeTitle(_ size: LibraryDisplay.PosterSize) -> String {
        switch size {
        case .small: return tr("Small")
        case .medium: return tr("Medium")
        case .large: return tr("Large")
        }
    }

    private var filterLabel: String {
        if model.filterCount == 0 {
            // For translators: the name of a filter on a library.
            return tr("Filter")
        }
        // For translators: {n} is how many filters are on.
        return tr("Filter · {n}", ["n": counted(model.filterCount)])
    }

    var body: some View {
        page
            .background { PageBackdrop(url: behind, covered: 1).ignoresSafeArea() }
            .task(id: app.catalogRevision) { await model.reset(app: app) }
            .task { await model.loadGenres(app: app) }
            .task(id: app.catalogRevision) { await loadPicks() }
            .task { await loadCollections() }
            .onChange(of: model.query) { if model.query != model.asked { Task { await model.reset(app: app) } } }
    }

    /// A handful of titles leaves most of the page empty, so a dimmed picture of one of them fills it.
    private var behind: URL? {
        guard tab == .library, let total = model.total, (1...6).contains(total), let account = app.account else { return nil }
        return model.items.lazy.compactMap { app.client?.artworkURL(account: account, item: $0, kind: .backdrop, width: platformValue(tv: 1920, touch: 1280)) }.first
    }

    // MARK: Apple TV

    #if os(tvOS)
    private var page: some View {
        HStack(spacing: 0) {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ViewThatFits(in: .horizontal) {
                        HStack(spacing: 10) { heading; tabRow; Spacer(minLength: 24); if tab == .library { controls } }
                        VStack(alignment: .leading, spacing: 14) {
                            HStack(spacing: 10) { heading; tabRow }
                            if tab == .library { HStack(spacing: 10) { controls } }
                        }
                    }
                    .frame(minHeight: 66)
                    .padding(.leading, Theme.gutter).padding(.trailing, railShown ? 20 : Theme.gutter)
                    .focusSection()
                    // The full width, so Down from the controls on the right finds a short row on the left.
                    content.frame(maxWidth: .infinity, alignment: .leading).focusSection()
                }
            }
            .scrollClipDisabled()
            .onScrollGeometryChange(for: Bool.self) { $0.contentOffset.y + $0.contentInsets.top > 60 } action: { _, past in pastControls = past }
            // Further down the line with the count has scrolled away; that is where a viewer wants it.
            .overlay(alignment: .topTrailing) {
                if pastControls, tab == .library, let place {
                    Text(place).look(.small, digits: true).padding(.horizontal, 18).padding(.vertical, 8)
                        .background(Theme.background, in: Capsule()).padding(.trailing, 12).offset(y: -20).accessibilityHidden(true)
                }
            }
            if railShown {
                LetterRail(letters: model.letters, jump: jump).padding(.trailing, 34).focusSection()
            }
        }
        .ignoresSafeArea(edges: .horizontal)
        .fullScreenCover(isPresented: $sorting) {
            // For translators: a button: choose the order of the titles in this list.
            TVPanel(tr("Sort")) {
                TVOptionList(selection: sort, options: LibraryQuery.Sort.allCases.map { ($0, $0.title) }) { if model.query.sort == .random { sorting = false } }
                if model.query.sort != .random {
                    SettingsBlock(tr("Order")) {
                        ForEach([false, true], id: \.self) { down in
                            Button { model.query.descending = down; sorting = false } label: {
                                TVRowLabel(title: orderTitle(down), trailing: .radio(model.query.descending == down))
                            }.buttonStyle(TVRowStyle())
                        }
                    }
                }
            }
        }
        .fullScreenCover(isPresented: $viewing) {
            TVPanel(tr("View")) {
                VStack(alignment: .leading, spacing: 28) {
                    TVOptionList(selection: chosenLook, options: LibraryLook.allCases.map { ($0, $0.title) }) { viewing = false }
                    if look != .list {
                        SettingsBlock(tr("Size")) { TVOptionList(selection: chosenSize, options: LibraryDisplay.PosterSize.allCases.map { ($0, sizeTitle($0)) }, opens: false) { viewing = false } }
                    }
                }
            }
        }
        .fullScreenCover(isPresented: $filtering) {
            // For translators: the name of a filter on a library.
            TVPanel(tr("Filter")) { LibraryFilterRows(model: model, library: library) { filtering = false } }.environmentObject(app)
        }
    }

    @ViewBuilder private var heading: some View {
        if atRoot {
            // The side bar's button sits here and already names the library.
            Color.clear.frame(width: 190, height: 1)
        } else {
            Text(title).look(.pageName).lineLimit(1).padding(.trailing, 18).accessibilityAddTraits(.isHeader)
        }
    }

    /// "12 / 330" while the remote stands on a title: its place in the whole library as sorted and filtered.
    private var place: String? {
        guard let standing, let index = model.items.firstIndex(where: { $0.id == standing }) else { return nil }
        return GridNavigation.positionLabel(focusedIndex: model.offset + index, total: model.total ?? 0)
    }

    private var tabRow: some View { TVTabs(tabs: tabs.map { ($0, tabTitle($0)) }, open: tab, choose: choose) }

    @ViewBuilder private var controls: some View {
        if let count = place ?? count { Text(count).look(.small, digits: true).foregroundStyle(Theme.muted).lineLimit(1).fixedSize().padding(.trailing, 10) }
        Button { sorting = true } label: {
            HStack(spacing: 10) {
                Text(model.query.sort.title)
                if model.query.sort != .random { Image(systemName: model.query.descending ? "arrow.down" : "arrow.up").look(.small, .bold) }
            }
        }
        .buttonStyle(TVChipStyle()).accessibilityLabel(tr("Sort: {order}", ["order": model.query.sort.title]))
        Button { filtering = true } label: { Label(filterLabel, systemImage: "line.3.horizontal.decrease") }
            .buttonStyle(TVChipStyle(selected: model.filterCount > 0))
        Button { viewing = true } label: { Label(tr("View"), systemImage: look.symbol) }
            .buttonStyle(TVChipStyle()).accessibilityLabel(tr("View: {look}", ["look": look.title]))
        if surprises { SurpriseButton(query: model.query) { Label(tr("Surprise me"), systemImage: "die.face.5").labelStyle(.iconOnly) }.buttonStyle(TVChipStyle()) }
        if canShuffle { ShuffleButton(library: library, query: model.query).buttonStyle(TVChipStyle()) }
    }
    #endif

    // MARK: iPhone and iPad

    #if os(iOS)
    private var page: some View {
        ScrollView {
            if tab == .library, !oneLine { controls.frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Theme.gutter).padding(.top, 4) }
            content
        }
        .overlay(alignment: .trailing) {
            if railShown, !lettersInALine { LetterRail(letters: model.letters, jump: jump) }
        }
        .safeAreaInset(edge: .top, spacing: 0) {
            if !tabs.isEmpty || oneLine {
                HStack(spacing: 16) {
                    if !tabs.isEmpty { tabRow }
                    if oneLine {
                        Spacer(minLength: 0)
                        if tab == .library { controls }
                    }
                }
                .padding(.horizontal, Theme.gutter).padding(.vertical, 8)
                .frame(maxWidth: .infinity, alignment: .leading)
                .background(Theme.background.opacity(0.97).ignoresSafeArea(edges: [.horizontal, .top]))
            }
        }
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if canShuffle, tab == .library || tab == .recommended {
                ToolbarItem(placement: .topBarTrailing) { ShuffleButton(library: library, query: model.query).labelStyle(.iconOnly) }
            }
        }
        .sheet(isPresented: $filtering) { LibraryFilterSheet(model: model, library: library).environmentObject(app) }
    }

    @ViewBuilder private var tabRow: some View {
        if textSize.isAccessibilitySize {
            // The system's segments stop growing before the largest type; a menu says the same in full.
            Menu {
                Picker(tr("Show"), selection: Binding(get: { tab }, set: choose)) { tabNames }
            } label: { LibraryChip(text: tabTitle(tab), symbol: nil, opens: true) }
        } else {
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 24) {
                    ForEach(tabs, id: \.self) { each in
                        Button(tabTitle(each)) { choose(each) }
                            .buttonStyle(LookTabStyle(open: each == tab))
                            .accessibilityAddTraits(each == tab ? .isSelected : [])
                    }
                }
            }
            .scrollBounceBehavior(.basedOnSize, axes: .horizontal)
        }
    }

    private var tabNames: some View {
        ForEach(tabs, id: \.self) { Text(tabTitle($0)).tag($0) }
    }

    private var controls: some View {
        WrappingRow(spacing: 8, lineSpacing: 8) {
            Menu {
                Picker(tr("Sort by"), selection: sort) { ForEach(LibraryQuery.Sort.allCases, id: \.self) { Text($0.title).tag($0) } }
                if model.query.sort != .random {
                    Picker(tr("Order"), selection: $model.query.descending) { ForEach([false, true], id: \.self) { Text(orderTitle($0)).tag($0) } }
                }
            } label: {
                LibraryChip(text: model.query.sort.title, symbol: model.query.sort == .random ? nil : (model.query.descending ? "arrow.down" : "arrow.up"), opens: true)
            }
            .accessibilityLabel(tr("Sort: {order}", ["order": model.query.sort.title]))
            Button { filtering = true } label: { LibraryChip(text: filterLabel, symbol: "line.3.horizontal.decrease", leading: true, on: model.filterCount > 0) }
            Menu {
                Picker(tr("View"), selection: chosenLook) { ForEach(LibraryLook.allCases, id: \.self) { Label($0.title, systemImage: $0.symbol).tag($0) } }
                if look != .list { Picker(tr("Size"), selection: chosenSize) { ForEach(LibraryDisplay.PosterSize.allCases, id: \.self) { Text(sizeTitle($0)).tag($0) } } }
            } label: { LibraryChip(text: tr("View"), symbol: look.symbol, leading: true) }
            .accessibilityLabel(tr("View: {look}", ["look": look.title]))
            if surprises { SurpriseButton(query: model.query) { LibraryChip(text: nil, symbol: "die.face.5") } }
            if let count { Text(count).look(.note).foregroundStyle(Theme.muted).padding(.leading, 6) }
        }
        .buttonStyle(.plain)
    }
    #endif

    // MARK: What the tabs show

    private var sort: Binding<LibraryQuery.Sort> {
        Binding(get: { model.query.sort }, set: { sort in
            guard sort != model.query.sort else { return }
            var query = model.query
            query.sort = sort; query.descending = sort.defaultDescending
            model.query = query
        })
    }

    private func orderTitle(_ descending: Bool) -> String {
        switch model.query.sort {
        // For translators: an order for a list, by name.
        case .name: return descending ? tr("Z to A") : tr("A to Z")
        case .rating: return descending ? tr("Best first") : tr("Lowest first")
        case .runtime: return descending ? tr("Longest first") : tr("Shortest first")
        default: return descending ? tr("Newest first") : tr("Oldest first")
        }
    }

    private func jump(_ letter: String) {
        let index = Catalog.letterJump(sortNames: model.names, letter: letter).index
        if index >= 0 { Task { await model.reset(app: app, at: index) } }
    }

    @ViewBuilder private var content: some View {
        switch tab {
        case .recommended:
            if let picks, !picks.isEmpty {
                VStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                    ForEach(picks) { row in
                        Shelf(title: row.title, items: row.items, wide: row.wide, captions: row.captions)
                    }
                }
                .padding(.vertical, platformValue(tv: 20, touch: 12))
            } else if picks == nil {
                LoadingShapes(page: .shelves).frame(height: Theme.posterWidth * 4)
            } else {
                MessageView(symbol: "sparkles.tv", title: tr("Nothing recommended in {library} yet.", ["library": library.name]), actionTitle: tr("See all titles")) { choose(.library) }
            }
        case .collections:
            LazyVGrid(columns: columns(wide: false), alignment: .leading, spacing: rowSpacing) {
                ForEach(collections) { gridCard($0, wide: false) }
            }.padding(gridInsets)
        case .genres:
            LazyVGrid(columns: columns(wide: true), alignment: .leading, spacing: rowSpacing) {
                ForEach(model.genres, id: \.self) { GenreCard(library: library, genre: $0) }
            }.padding(gridInsets)
        case .library: titles
        }
    }

    @ViewBuilder private var titles: some View {
        if model.filterCount > 0 { activeFilters }
        if railShown, lettersInALine { LetterStrip(letters: model.letters, jump: jump) }
        if model.offset > 0 {
            Button { Task { await model.reset(app: app, at: max(0, model.offset - 100)) } } label: { Label(tr("Earlier titles"), systemImage: "chevron.up") }
                #if os(tvOS)
                .buttonStyle(TVChipStyle())
                #else
                .buttonStyle(.bordered).buttonBorderShape(.capsule)
                #endif
                .frame(maxWidth: .infinity).padding(.top, 12)
        }
        LazyVGrid(columns: look == .list ? [GridItem(.flexible())] : columns(wide: wide, scale: display.size.scale), alignment: .leading, spacing: look == .list ? platformValue(tv: 8, touch: 2) : rowSpacing) {
            ForEach(model.items) { item in
                Group { if look == .list { listRow(item) } else { gridCard(item, wide: wide) } }
                    #if os(tvOS)
                    .focused($standing, equals: item.id)
                    #endif
                    .onAppear { if item.id == model.items.last?.id { Task { await model.loadMore(app: app) } } }
            }
        }
        .padding(gridInsets)
        if model.loading, model.items.isEmpty { LoadingShapes(page: .posters).frame(height: Theme.posterWidth * 3.4) }
        if model.items.isEmpty, !model.loading {
            if let error = model.error {
                MessageView(symbol: "wifi.exclamationmark", title: tr("Couldn't load this library"), message: error, actionTitle: tr("Try again")) { Task { await model.reset(app: app) } }
            } else if model.total == 0 {
                if model.filterCount > 0 {
                    MessageView(symbol: "line.3.horizontal.decrease.circle", title: LibraryFilters.emptyLabel(collectionType: library.collectionType), actionTitle: tr("Clear filters")) { model.clearFilters() }
                } else {
                    MessageView(symbol: library.symbol, title: tr("Nothing here yet"))
                }
            }
        }
    }

    /// The alphabet down the side needs height: the largest text and a phone held sideways get it as a line instead.
    private var lettersInALine: Bool {
        #if os(iOS)
        textSize.isAccessibilitySize || height == .compact
        #else
        textSize.isAccessibilitySize
        #endif
    }

    private var rowSpacing: CGFloat { platformValue(tv: 48, touch: 20) }
    private var gridInsets: EdgeInsets {
        let rail = railShown && !lettersInALine
        return EdgeInsets(top: platformValue(tv: 34, touch: 14), leading: Theme.gutter,
                          bottom: platformValue(tv: 60, touch: 24), trailing: rail ? platformValue(tv: 30, touch: 32) : Theme.gutter)
    }

    private func columns(wide: Bool, scale: CGFloat = 1) -> [GridItem] {
        #if os(tvOS)
        let (least, most, gap): (CGFloat, CGFloat, CGFloat) = wide ? (380, 420, 40) : (248, 260, 40)
        #else
        let roomy = width == .regular
        let large = textSize.isAccessibilitySize
        let (least, most, gap): (CGFloat, CGFloat, CGFloat) = wide ? (roomy ? 220 : (large ? 300 : 160), 520, 14) : (roomy ? 142 : (large ? 150 : 104), 220, 14)
        #endif
        return [GridItem(.adaptive(minimum: least * scale, maximum: most * max(1, scale)), spacing: gap, alignment: .top)]
    }

    @ViewBuilder private func gridCard(_ item: MediaItem, wide: Bool) -> some View {
        #if os(tvOS)
        ItemCard(item: item, wide: wide, width: wide ? 380 * display.size.scale : nil, route: item.route(in: model.query))
        #else
        NavigationLink(value: item.route(in: model.query)) { GridPoster(item: item, wide: wide) }
            .buttonStyle(.plain)
            .contextMenu { ItemActions(item: item) }
        #endif
    }

    private func listRow(_ item: MediaItem) -> some View {
        let facts = [item.cardSubtitle, item.type == "Series" ? nil : Format.remaining(item) ?? Format.runtime(item.runTimeTicks), item.officialRating].compactMap { $0 }.joined(separator: " · ")
        return NavigationLink(value: item.route(in: model.query)) {
            HStack(spacing: platformValue(tv: 28, touch: 14)) {
                ItemArtwork(item: item, width: 200)
                    .frame(width: platformValue(tv: 84, touch: 54), height: platformValue(tv: 126, touch: 81))
                    .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                #if os(tvOS)
                TVRowLabel(title: item.name, note: facts)
                #else
                SettingsRowText(title: item.name, note: facts)
                #endif
                Spacer(minLength: 0)
                WatchBadge(item: item)
            }
            .contentShape(Rectangle())
        }
        #if os(tvOS)
        .buttonStyle(TVRowStyle())
        #else
        .buttonStyle(.plain).padding(.vertical, 6)
        #endif
        .contextMenu { ItemActions(item: item) }
    }

    private var activeFilters: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: platformValue(tv: 12, touch: 8)) {
                ForEach(model.filterLabels, id: \.0) { key, label in
                    Button { model.removeFilter(key) } label: { chip(label, "xmark") }.accessibilityLabel(tr("Remove filter: {filter}", ["filter": label]))
                }
                Button { model.clearFilters() } label: { chip(tr("Clear all"), nil) }
            }
            #if os(tvOS)
            .buttonStyle(TVChipStyle())
            #else
            .buttonStyle(.plain)
            #endif
            .padding(.horizontal, Theme.gutter).padding(.vertical, platformValue(tv: 12, touch: 6))
        }
        .scrollClipDisabled()
        #if os(tvOS)
        .focusSection()
        #endif
    }

    @ViewBuilder private func chip(_ text: String, _ symbol: String?) -> some View {
        #if os(tvOS)
        HStack(spacing: 10) { Text(text); if let symbol { Image(systemName: symbol).look(.small) } }
        #else
        LibraryChip(text: text, symbol: symbol)
        #endif
    }

    private func loadPicks() async {
        guard !tabs.isEmpty, let account = app.account, let client = app.client else { return }
        // Coming back refreshes in one step; only a first visit fills in row by row.
        let first = picks?.isEmpty != false
        var rows: [HomeRow]?
        for await ready in client.libraryRows(account: account, library: library) {
            rows = ready
            if first { picks = ready }
        }
        if !Task.isCancelled { picks = rows ?? picks ?? [] }
    }

    private func loadCollections() async {
        guard !tabs.isEmpty, let account = app.account, let client = app.client else { return }
        var found: [MediaItem] = []
        while !Task.isCancelled, let page = try? await client.browsePage(account: account, parentID: library.id,
                startIndex: found.count, recursive: true, includeItemTypes: "BoxSet"), !page.items.isEmpty {
            found += page.items
            if found.count >= page.totalRecordCount { break }
        }
        collections = found
    }
}

/// A genre with a picture from one of its titles.
private struct GenreCard: View {
    @EnvironmentObject private var app: AppModel
    let library: MediaItem
    let genre: String
    @State private var item: MediaItem?

    var body: some View {
        #if os(tvOS)
        VStack(alignment: .leading, spacing: 14) {
            NavigationLink(value: Route.genre(library, genre)) { picture.frame(width: 380, height: 214) }.buttonStyle(.lookCard).accessibilityLabel(genre)
            Text(genre).look(.small, .semibold).lineLimit(1).accessibilityHidden(true)
        }
        .task(id: genre) { await load() }
        #else
        NavigationLink(value: Route.genre(library, genre)) {
            VStack(alignment: .leading, spacing: 8) {
                Color.clear.aspectRatio(16 / 9, contentMode: .fit).overlay { picture }
                    .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
                Text(genre).look(.cardTitle).lineLimit(2)
            }
        }
        .buttonStyle(.plain)
        .task(id: genre) { await load() }
        #endif
    }

    private var picture: some View {
        ArtworkImage(url: item.flatMap { item in app.account.flatMap { app.client?.artworkURL(account: $0, item: item, kind: .wide, width: 640) } }, placeholderSymbol: "theatermasks")
    }

    private func load() async {
        guard item == nil, let account = app.account, let client = app.client else { return }
        var query = LibraryQuery(parentID: library.id, collectionType: library.collectionType)
        query.facets.genre = genre
        query.sort = .rating; query.descending = true
        item = try? await client.libraryPage(account: account, query: query, startIndex: 0, limit: 6).items.randomElement()
    }
}

#if os(iOS)
/// The outlined controls over a library's grid.
struct LibraryChip: View {
    let text: String?
    let symbol: String?
    var leading = false
    var opens = false
    var on = false

    var body: some View {
        HStack(spacing: 6) {
            if leading, let symbol { Image(systemName: symbol).look(.note, .semibold).foregroundStyle(on ? Theme.amber : Theme.text) }
            if let text { Text(text).lineLimit(1) }
            if !leading, let symbol { Image(systemName: symbol).look(text == nil ? .facts : .small).foregroundStyle(on ? Theme.amber : Theme.text) }
            if opens { Image(systemName: "chevron.down").look(.small, .bold).foregroundStyle(Theme.muted) }
        }
        .look(.cardTitle)
        .foregroundStyle(Theme.text)
        .padding(.horizontal, 14)
        .frame(minHeight: DesignTokens.pillHeight)
        .background(Capsule().fill(Theme.quietButton))
        .padding(.vertical, 4)
        .contentShape(Rectangle())
    }
}

/// Everything a library can be narrowed by, on one page. Each choice applies at once; the button says what is left.
private struct LibraryFilterSheet: View {
    @ObservedObject var model: LibraryGridModel
    let library: MediaItem
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            // For translators: the name of a filter on a library.
            SettingsPage(title: tr("Filter")) { LibraryFilterRows(model: model, library: library) { dismiss() } }
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    if model.filterCount > 0 { ToolbarItem(placement: .cancellationAction) { Button(tr("Clear all")) { model.clearFilters() } } }
                    ToolbarItem(placement: .confirmationAction) { Button(tr("Done")) { dismiss() } }
                }
                .safeAreaInset(edge: .bottom) {
                    Button { dismiss() } label: { Text(LibraryFilterRows.showing(model, library)).frame(maxWidth: .infinity) }
                        .primaryAction().padding(.horizontal, 20).padding(.vertical, 10)
                }
        }
        .environment(\.playingBarsHeight, 0)
    }
}
#endif

struct LibraryFilterRows: View {
    @ObservedObject var model: LibraryGridModel
    let library: MediaItem
    let done: () -> Void
    private var shows: Bool { library.collectionType == "tvshows" }

    static func showing(_ model: LibraryGridModel, _ library: MediaItem) -> String {
        guard let total = model.total else { return tr("Show titles") }
        guard total > 0 else { return tr("Nothing matches") }
        let count = counted(total)
        switch library.collectionType {
        case "tvshows": return trn(total, "Show {count} show", "Show {count} shows", ["count": count])
        case "movies": return trn(total, "Show {count} movie", "Show {count} movies", ["count": count])
        default: return trn(total, "Show {count} title", "Show {count} titles", ["count": count])
        }
    }

    var body: some View {
        SettingsBlock {
            SettingsChoice(tr("Watched or not"), selection: watched, options: [
                (nil as LibraryFilters.WatchState?, tr("Any")),
                // For translators: a filter: titles not watched yet.
                (.unwatched, tr("Unwatched")),
                (.inProgress, tr("In progress")),
                (.watched, tr("Watched")),
            ])
            has(tr("Favorites"), \.favorite)
            if shows {
                SettingsChoice(tr("Still being made"), selection: $model.query.facets.status, options: [
                    (nil as LibraryFilters.SeriesStatus?, tr("Any")),
                    // For translators: whether a show is over or new episodes still come.
                    (.continuing, tr("Still running")),
                    // For translators: whether a show is over or new episodes still come.
                    (.ended, tr("Ended")),
                ])
            }
        }
        SettingsBlock {
            if model.fixedGenre == nil { facet(tr("Genre"), model.genres, $model.query.facets.genre) }
            LibraryNameRow(title: tr("Studio"), value: model.query.facets.studio) { [library] client, account, term in
                try await client.studios(account: account, library: library.id, term: term)
            } pick: { model.query.facets.studio = $0?.name }
            if !model.tags.isEmpty {
                LibraryNameRow(title: tr("Tag"), value: model.query.facets.tag) { [tags = model.tags] _, _, term in
                    // Not shown: Jellyfin item type.
                    tags.filter { term.isEmpty || $0.localizedStandardContains(term) }.prefix(200).map { MediaItem(id: "tag:" + $0, name: $0, type: "Tag") }
                } pick: { model.query.facets.tag = $0?.name }
            }
            if !model.years.isEmpty {
                SettingsChoice(tr("Year"), selection: $model.query.facets.year, options: [(nil as Int?, tr("Any"))] + model.years.map { (Optional($0), String($0)) })
            }
            facet(tr("Age rating"), model.ratings, $model.query.facets.officialRating)
            SettingsChoice(tr("Picture quality"), selection: $model.query.facets.resolution, options: qualities)
        }
        SettingsBlock {
            language(tr("Audio language"), model.audio, $model.query.facets.audio)
            language(tr("Subtitle language"), model.subtitles, $model.query.facets.subtitles)
            has(tr("Has subtitles"), \.hasSubtitles)
            has(tr("Has a trailer"), \.hasTrailer)
            has(tr("Has extras"), \.hasExtras)
            LibraryNameRow(title: tr("Person"), value: model.query.facets.personId == nil ? nil : model.query.facets.personName) { [library] client, account, term in
                try await client.people(account: account, library: library.id, term: term)
            } pick: { person in
                var facets = model.query.facets
                facets.personId = person?.id; facets.personName = person?.name
                model.query.facets = facets
            }
        }
        #if os(tvOS)
        SettingsBlock {
            Button(action: done) { TVRowLabel(title: Self.showing(model, library)) }.buttonStyle(TVRowStyle(selected: true))
            if model.filterCount > 0 { SettingsButton(tr("Clear all")) { model.clearFilters() } }
        }
        .padding(.top, 20)
        #endif
    }

    /// The server knows only two things about a show's picture: whether it has HD episodes, and whether it has 4K ones.
    private var qualities: [(LibraryFilters.Resolution?, String)] {
        // For translators: any picture resolution.
        let any = trIn("resolution", "Any")
        if shows { return [(nil, any), (.hd, tr("HD or better")), (.uhd, LibraryFilters.Resolution.uhd.summary)] }
        return [(nil, any)] + [LibraryFilters.Resolution.sd, .hd, .fullHD, .uhd].map { (Optional($0), $0.summary) }
    }

    private var watched: Binding<LibraryFilters.WatchState?> {
        Binding(get: {
            model.query.facets.watchState
        }, set: { model.query.facets = model.query.facets.with($0) })
    }

    private func has(_ title: String, _ key: WritableKeyPath<LibraryFilters, Bool?>) -> some View {
        SettingsToggle(title, isOn: Binding(get: { model.query.facets[keyPath: key] == true }, set: { model.query.facets[keyPath: key] = $0 ? true : nil }))
    }

    @ViewBuilder private func language(_ title: String, _ values: [FilterLanguage], _ value: Binding<FilterLanguage?>) -> some View {
        if !values.isEmpty {
            SettingsChoice(title, selection: value, options: [(nil as FilterLanguage?, tr("Any"))] + values.map { (Optional($0), $0.name) })
        }
    }

    @ViewBuilder private func facet(_ title: String, _ values: [String], _ value: Binding<String?>) -> some View {
        if !values.isEmpty {
            SettingsChoice(title, selection: value, options: [(nil as String?, tr("Any"))] + values.map { (Optional($0), $0) })
        }
    }
}

/// iPhone/iPad grid cell that fills its column width.
struct GridPoster: View {
    @EnvironmentObject private var app: AppModel
    let item: MediaItem
    var wide = false
    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Color.clear
                .aspectRatio(wide ? 16 / 9 : 2 / 3, contentMode: .fit)
                .overlay {
                    ItemArtwork(item: item, wide: wide, width: 480)
                }
                .cardMarks(item)
                .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
            Text(item.name).look(.cardTitle).lineLimit(1)
            if let subtitle = item.cardSubtitle { Text(subtitle).look(.small).foregroundStyle(Theme.muted).lineLimit(1) }
        }
        .accessibilityElement(children: .combine)
    }
}

/// The letters beside the grid, top to bottom, with the ones that lead nowhere kept quiet in their place.
struct LetterRail: View {
    let letters: [String]
    let jump: (String) -> Void

    private static let latin = ["#"] + (65...90).map { String(UnicodeScalar($0)) }
    private var shown: [String] { letters.allSatisfy(Self.latin.contains) ? Self.latin : letters }

    #if os(tvOS)
    var body: some View {
        VStack(spacing: 0) {
            ForEach(shown, id: \.self) { letter in
                if letters.contains(letter) {
                    Button { jump(letter) } label: { Text(letter) }.buttonStyle(TVLetterStyle()).accessibilityLabel(tr("Jump to {letter}", ["letter": letter]))
                } else {
                    Text(letter).font(.system(size: 20, weight: .semibold)).foregroundStyle(Theme.muted.opacity(0.3)).frame(width: 40, height: 33).accessibilityHidden(true)
                }
            }
        }
        .frame(maxHeight: .infinity)
    }
    #else
    @State private var under: String?
    private let height: CGFloat = 17

    var body: some View {
        VStack(spacing: 0) {
            ForEach(shown, id: \.self) { letter in
                Text(letter).font(.system(size: 11, weight: .bold))
                    .foregroundStyle(letters.contains(letter) ? Theme.text : Theme.quiet.opacity(0.5))
                    .frame(width: 28, height: height)
                    .accessibilityHidden(!letters.contains(letter))
                    .accessibilityLabel(tr("Jump to {letter}", ["letter": letter]))
                    .accessibilityAddTraits(.isButton)
                    .accessibilityAction { jump(letter) }
            }
        }
        .padding(.vertical, 6)
        .contentShape(Rectangle())
        // As in the system's own index: slide along the letters, and the one under the finger opens on release.
        .gesture(DragGesture(minimumDistance: 0)
            .onChanged { value in
                let index = min(max(0, Int((value.location.y - 6) / height)), shown.count - 1)
                under = nearest(index)
            }
            .onEnded { _ in if let under { jump(under) }; under = nil })
        .overlay(alignment: .leading) {
            if let under {
                Text(under).font(.system(size: 34, weight: .bold)).foregroundStyle(Theme.text)
                    .frame(width: 64, height: 64).background(RoundedRectangle(cornerRadius: 16, style: .continuous).fill(Theme.raised))
                    .offset(x: -76).allowsHitTesting(false).accessibilityHidden(true)
            }
        }
        .sensoryFeedback(.selection, trigger: under) { _, new in new != nil }
    }

    /// The letter at a place in the rail, or the closest one that has titles.
    private func nearest(_ index: Int) -> String? {
        shown.indices.filter { letters.contains(shown[$0]) }.min { abs($0 - index) < abs($1 - index) }.map { shown[$0] }
    }
    #endif
}

/// The largest type sizes: big letters in a row of their own.
struct LetterStrip: View {
    @Environment(\.dynamicTypeSize) private var textSize
    let letters: [String]
    let jump: (String) -> Void
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 0) {
                ForEach(letters, id: \.self) { letter in
                    Button { jump(letter) } label: {
                        Text(letter).look(.button).padding(.horizontal, textSize.isAccessibilitySize ? 12 : 0)
                            .frame(minWidth: 44, minHeight: 44)
                    }.accessibilityLabel(tr("Jump to {letter}", ["letter": letter]))
                }
            }.padding(.horizontal, Theme.gutter).padding(.vertical, 8)
        }
    }
}

/// BROWSE-13: opens the page of one title that fits the filters, for people who can't decide. It never plays by itself.
struct SurpriseButton<Face: View>: View {
    @EnvironmentObject private var app: AppModel
    let query: LibraryQuery
    @ViewBuilder let face: () -> Face
    @State private var looking = false
    @State private var found: MediaItem?
    @State private var error: String?

    var body: some View {
        Button(action: look, label: face)
            .disabled(looking)
            // For translators: a button that opens a film or show picked at random.
            .accessibilityLabel(tr("Surprise me"))
            .navigationDestination(item: $found) { DetailView(seed: $0).modifier(MiniPlayerClearance()) }
            .alert(tr("Surprise me"), isPresented: Binding(get: { error != nil }, set: { if !$0 { error = nil } })) {
                Button(tr("OK")) { error = nil }
            } message: { Text(error ?? "") }
    }

    private func look() {
        guard let account = app.account, let client = app.client else { return }
        looking = true
        Task {
            defer { looking = false }
            do {
                let item = try await client.surprise(account: account, query: query)
                guard app.account == account else { return }
                if let item { found = item } else { error = tr("Nothing found") }
            } catch { self.error = error.localizedDescription }
        }
    }
}

/// Plays something from here: the titles as filtered, in a random order.
struct ShuffleButton: View {
    @EnvironmentObject private var app: AppModel
    let library: MediaItem
    let query: LibraryQuery
    /// False plays them in the order shown (a collection's Play all).
    var shuffles = true
    @State private var loading = false
    @State private var error: String?

    var body: some View {
        Button(action: start) { Label(shuffles ? tr("Shuffle") : tr("Play all"), systemImage: shuffles ? "shuffle" : "play.fill") }
            .disabled(loading)
            .accessibilityHint(shuffles ? tr("Plays something from here") : "")
            .alert(tr("Couldn't start playback"), isPresented: Binding(get: { error != nil }, set: { if !$0 { error = nil } })) {
                Button(tr("OK")) { error = nil }
            } message: { Text(error ?? "") }
    }

    private func start() {
        guard let account = app.account, let client = app.client else { return }
        loading = true
        Task {
            defer { loading = false }
            do {
                let items = try await client.libraryQueue(account: account, library: library, query: query, shuffle: shuffles)
                guard app.account == account else { return }
                guard !items.isEmpty else { error = tr("Nothing here can be played."); return }
                app.play(list: items, shuffled: shuffles, name: library.name)
            } catch { self.error = error.localizedDescription }
        }
    }
}

/// A filter with too many names for a list: the row opens a page to search them.
private struct LibraryNameRow: View {
    let title: String
    let value: String?
    let find: @Sendable (JellyfinClient, Account, String) async throws -> [MediaItem]
    let pick: (MediaItem?) -> Void
    #if os(tvOS)
    @State private var choosing = false
    #endif

    var body: some View {
        #if os(tvOS)
        SettingsButton(title, value: value ?? tr("Any")) { choosing = true }
            .sheet(isPresented: $choosing) { NavigationStack { LibraryNamePicker(title: title, chosen: value, find: find, pick: pick) } }
        #else
        NavigationLink { LibraryNamePicker(title: title, chosen: value, find: find, pick: pick) } label: {
            SettingsRowText(title: title, value: value ?? tr("Any"))
        }
        #endif
    }
}

private struct LibraryNamePicker: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dismiss) private var dismiss
    let title: String
    let chosen: String?
    let find: @Sendable (JellyfinClient, Account, String) async throws -> [MediaItem]
    let pick: (MediaItem?) -> Void
    @State private var query = ""
    @State private var results: [MediaItem]?
    @State private var error: String?

    var body: some View {
        List {
            if chosen != nil { row(tr("Any"), nil) }
            if let error { Text(error).foregroundStyle(Theme.muted) }
            ForEach(results ?? []) { row($0.name, $0) }
            if results == nil, error == nil { ProgressView().frame(maxWidth: .infinity) }
        }
        #if os(iOS)
        .scrollContentBackground(.hidden).pageBackground().navigationBarTitleDisplayMode(.inline)
        #endif
        .navigationTitle(title)
        .searchable(text: $query)
        .task(id: query) {
            guard let account = app.account, let client = app.client else { return }
            do {
                if results != nil { try await Task.sleep(for: .milliseconds(250)) }
                let found = try await find(client, account, query.trimmingCharacters(in: .whitespaces))
                try Task.checkCancellation()
                results = found
                error = found.isEmpty ? tr("Nothing found") : nil
            } catch { if !Task.isCancelled { self.error = error.localizedDescription } }
        }
    }

    private func row(_ name: String, _ item: MediaItem?) -> some View {
        Button { pick(item); dismiss() } label: {
            HStack {
                Text(name)
                Spacer(minLength: 0)
                if item != nil, name == chosen { Image(systemName: "checkmark").foregroundStyle(Theme.amber) }
            }
            .contentShape(.rect)
        }
        #if os(iOS)
        .buttonStyle(.plain).listRowBackground(Theme.surface)
        #endif
        .accessibilityAddTraits(item != nil && name == chosen ? .isSelected : [])
    }
}
