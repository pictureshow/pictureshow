// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import Combine
import PictureshowCore

/// The Libraries tab: every library the viewer can see.
struct LibrariesView: View {
    @EnvironmentObject private var app: AppModel
    @State private var reachNotice: HomeNotice?
    @StateObject private var libraries = Loader<[MediaItem]>()

    var body: some View {
        Group {
            switch libraries.phase {
            case .loading: ProgressView().frame(maxWidth: .infinity, maxHeight: .infinity)
            case .failed(let message):
                if let notice = reachNotice, notice.watchDownloads {
                    VStack {
                        MessageView(symbol: "wifi.exclamationmark", title: notice.text ?? message, actionTitle: "Watch downloads") { app.showingDownloads = true }
                        Button("Try again") { Task { await reload() } }
                    }
                } else {
                    MessageView(symbol: "wifi.exclamationmark", title: "Couldn't load your libraries", message: message, actionTitle: "Try again") { Task { await reload() } }
                }
            case .loaded(let items):
                ScrollView {
                    if let notice = reachNotice, let text = notice.text {
                        VStack(alignment: .leading, spacing: 8) {
                            Text(text)
                            if notice.watchDownloads { Button("Watch downloads") { app.showingDownloads = true } }
                            Button("Try again") { Task { await reload() } }
                        }.frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Theme.gutter)
                    }
                    #if os(tvOS)
                    // tvOS pins a navigation title while the page scrolls under it, so the TV title is content.
                    Text("Libraries").font(.title2.weight(.bold)).accessibilityAddTraits(.isHeader)
                        .frame(maxWidth: .infinity, alignment: .leading).padding(.horizontal, Theme.gutter)
                    #endif
                    SyncStayBanner(sync: app.syncPlay).padding(.top, 12)
                    LazyVGrid(columns: [GridItem(.adaptive(minimum: platformValue(tv: 420, touch: 300)), spacing: Theme.cardSpacing)], spacing: platformValue(tv: 56, touch: 16)) {
                        // LIVE-01: Live TV is its own card; a server view typed livetv isn't repeated as a library.
                        if app.liveTVOffered { LiveTVTile(width: nil) }
                        ForEach(items.filter { !$0.isLiveTvLibrary }) { library in LibraryTile(library: library, width: nil) }
                    }
                    .padding(Theme.gutter)
                }
            }
        }
        .pageBackground()
        #if os(iOS)
        .navigationTitle("Libraries")
        #endif
        .task(id: app.catalogRevision) { await reload() }
        .refreshable { await reload() }
        #if os(iOS)
        .onReceive(app.downloads.networkChanges.debounce(for: .milliseconds(300), scheduler: RunLoop.main)) { Task { await reload() } }
        #endif
    }

    private func reload() async {
        await libraries.load(app: app, discardFailedValue: true) { account, client in
            do {
                let fresh = try await client.views(account: account)
                try Task.checkCancellation()
                guard app.account == account else { throw CancellationError() }
                reachNotice = nil
                return fresh
            } catch ClientError.network {
                guard app.account == account, !Task.isCancelled else { throw CancellationError() }
                let previous = libraries.value ?? []
                reachNotice = HomeNotice(unreachable: true, error: ClientError.network.localizedDescription, hasContent: !previous.isEmpty,
                                         hasDownloads: app.downloads.hasReady(account), serverName: account.server.displayName(among: app.servers))
                if previous.isEmpty { throw ClientError.network }
                return previous
            } catch {
                if app.account == account && !Task.isCancelled { reachNotice = nil }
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
    @Published var studios: [String] = []
    @Published var years: [Int] = []
    @Published var names: [String] = []
    @Published var letters: [String] = []
    @Published var offset = 0
    private var generation = 0

    init(library: MediaItem) {
        query = LibraryQuery(parentID: library.id, collectionType: library.collectionType ?? (library.type == "BoxSet" ? "boxsetitems" : nil))
        if let saved = UserDefaults.standard.string(forKey: "librarySort.\(library.id)"), let sort = LibraryQuery.Sort(rawValue: saved) {
            query.sort = sort
            query.descending = UserDefaults.standard.bool(forKey: "librarySortDescending.\(library.id)")
        }
    }

    var hasMore: Bool { total.map { offset + items.count < $0 } ?? true }

    func reset(app: AppModel, at index: Int? = nil) async {
        loading = false
        offset = index ?? 0
        if index == nil { names = []; letters = [] }
        generation += 1
        items = []; total = nil; error = nil
        UserDefaults.standard.set(query.sort.rawValue, forKey: "librarySort.\(query.parentID)")
        UserDefaults.standard.set(query.descending, forKey: "librarySortDescending.\(query.parentID)")
        let mine = generation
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
        years = (facets["Years"] as? [Int] ?? []).sorted(by: >)
        ratings = facets["OfficialRatings"] as? [String] ?? []
        studios = facets["Studios"] as? [String] ?? []
    }
}

struct LibraryView: View {
    @EnvironmentObject private var app: AppModel
    let library: MediaItem
    @StateObject private var model: LibraryGridModel

    @State private var chosen: Catalog.LibraryTab?
    @State private var collections: [MediaItem] = []
    @State private var picks: [HomeRow]?
    @AppStorage("libraryList") private var list = false

    private var tabs: [Catalog.LibraryTab] {
        Catalog.libraryTabs(collectionType: library.collectionType, collections: collections.count, genres: model.genres.count)
    }
    private var tab: Catalog.LibraryTab { chosen ?? tabs.first ?? .library }
    private var filtered: Bool { !model.query.filters.isEmpty || !model.query.genres.isEmpty || !model.query.facets.constraintKeys.isEmpty }
    private func clear() {
        model.query.filters = []; model.query.genres = []; model.query.facets = .init()
    }

    init(library: MediaItem) {
        self.library = library
        _model = StateObject(wrappedValue: LibraryGridModel(library: library))
    }

    private var wide: Bool { ["homevideos", "musicvideos"].contains(library.collectionType ?? "") }

    var body: some View {
        ScrollView {
            #if os(tvOS)
            HStack(alignment: .firstTextBaseline) {
                Text(library.name).font(.title2.weight(.bold))
                if let total = model.total { Text("\(total) titles").font(.callout).foregroundStyle(Theme.muted) }
                Spacer()
                if tab == .library { controls }
            }
            .padding(.horizontal, Theme.gutter)
            .focusSection()
            #endif
            if !tabs.isEmpty {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack {
                        ForEach(tabs, id: \.self) { value in
                            Button(value == .library ? "All" : value.rawValue) { chosen = value }
                                .buttonStyle(.bordered)
                                .tint(value == tab ? Color.accentColor : .secondary)
                                .accessibilityAddTraits(value == tab ? .isSelected : [])
                        }
                    }.padding(.horizontal, Theme.gutter).padding(.vertical, 12)
                }
            }
            switch tab {
            case .recommended:
                if let picks, !picks.isEmpty {
                    ForEach(picks) { row in
                        Shelf(title: row.title, items: row.items, wide: row.wide, captions: row.captions)
                    }
                } else if picks == nil { ProgressView() }
                else { Button("See all titles") { chosen = .library } }
            case .collections:
                LazyVGrid(columns: columns, spacing: Theme.cardSpacing) {
                    ForEach(collections) { gridCard($0) }
                }.padding(Theme.gutter)
            case .genres:
                LazyVGrid(columns: [GridItem(.adaptive(minimum: platformValue(tv: 380, touch: 150)))]) {
                    ForEach(model.genres, id: \.self) { genre in
                        Button { clear(); model.query.genres = [genre]; chosen = .library } label: {
                            Text(genre).frame(maxWidth: .infinity, minHeight: 56)
                        }.buttonStyle(.bordered)
                    }
                }.padding(Theme.gutter)
            case .library:
                titles
            }
        }
        .pageBackground()
        #if os(iOS)
        .navigationTitle(library.name)
        .toolbar {
            ToolbarItem(placement: .topBarTrailing) { if tab == .library { controls } }
        }
        #endif
        .task(id: app.catalogRevision) { await model.reset(app: app) }
        .task { await model.loadGenres(app: app) }
        .task(id: app.catalogRevision) {
            guard !tabs.isEmpty, let account = app.account, let client = app.client else { return }
            async let rows = client.recommendations(account: account, library: library)
            let latest = (try? await client.latest(account: account, parentID: library.id)) ?? []
            picks = (latest.isEmpty ? [] : [HomeRow(id: "latest", title: "Recently added", items: latest)]) + (await rows)
        }
        .task {
            guard !tabs.isEmpty, let account = app.account, let client = app.client else { return }
            var found: [MediaItem] = []
            while !Task.isCancelled, let page = try? await client.browsePage(account: account, parentID: library.id,
                    startIndex: found.count, recursive: true, includeItemTypes: "BoxSet"), !page.items.isEmpty {
                found += page.items
                if found.count >= page.totalRecordCount { break }
            }
            collections = found
        }
        .onChange(of: model.query) { Task { await model.reset(app: app) } }
    }

    @ViewBuilder private var titles: some View {
            if filtered { activeFilters }
            if Catalog.letterRailShown(sortBy: model.query.sort.rawValue, available: model.letters, total: model.total) {
                LetterStrip(letters: model.letters) { letter in
                    let index = Catalog.letterJump(sortNames: model.names, letter: letter).index
                    if index >= 0 { Task { await model.reset(app: app, at: index) } }
                }
            }
            if model.offset > 0 {
                Button("Previous titles") { Task { await model.reset(app: app, at: max(0, model.offset - 100)) } }
            }
            LazyVGrid(columns: list ? [GridItem(.flexible())] : columns, alignment: .leading, spacing: platformValue(tv: 56, touch: 22)) {
                ForEach(model.items) { item in
                    Group {
                        if list {
                            NavigationLink(value: item.route(in: model.query)) {
                                HStack {
                                    ArtworkImage(url: app.account.flatMap { app.client?.artworkURL(account: $0, item: item, kind: .poster, width: 200) }, placeholderSymbol: item.symbol)
                                        .frame(width: platformValue(tv: 90, touch: 56), height: platformValue(tv: 135, touch: 84)).clipped()
                                    VStack(alignment: .leading) {
                                        Text(item.name).font(.headline)
                                        if let subtitle = item.cardSubtitle { Text(subtitle).font(.subheadline).foregroundStyle(.secondary) }
                                    }
                                    Spacer()
                                    WatchBadge(item: item)
                                }.contentShape(Rectangle())
                            }.contextMenu { ItemActions(item: item) }
                        } else { gridCard(item) }
                    }.onAppear { if item.id == model.items.last?.id { Task { await model.loadMore(app: app) } } }
                }
            }.padding(Theme.gutter)
            if model.loading { ProgressView().padding(30) }
            if model.items.isEmpty, !model.loading {
                if let error = model.error {
                    MessageView(symbol: "wifi.exclamationmark", title: "Couldn't load this library", message: error, actionTitle: "Try again") { Task { await model.reset(app: app) } }
                } else if model.total == 0 {
                    MessageView(symbol: "line.3.horizontal.decrease.circle", title: "No matches", message: "Nothing in \(library.name) matches these filters.", actionTitle: "Clear filters") {
                        clear()
                    }
                }
            }
    }

    private var columns: [GridItem] {
        [GridItem(.adaptive(minimum: wide ? platformValue(tv: 380, touch: 220) : platformValue(tv: 248, touch: 108), maximum: wide ? 520 : platformValue(tv: 260, touch: 180)), spacing: platformValue(tv: 48, touch: 14), alignment: .top)]
    }

    @ViewBuilder private func gridCard(_ item: MediaItem) -> some View {
        #if os(tvOS)
        ItemCard(item: item, wide: wide, route: item.route(in: model.query))
        #else
        NavigationLink(value: item.route(in: model.query)) { GridPoster(item: item, wide: wide) }
            .buttonStyle(.plain)
            .contextMenu { ItemActions(item: item) }
        #endif
    }

    private var controls: some View {
        HStack(spacing: 18) {
            Menu {
                Button { list.toggle() } label: { Label(list ? "Grid" : "List", systemImage: list ? "square.grid.2x2" : "list.bullet") }
                if ["movies","tvshows","musicvideos"].contains(library.collectionType ?? "") {
                    Button {
                        guard let account = app.account, let client = app.client else { return }
                        var query = model.query
                        query.sort = .random
                        Task {
                            if let item = try? await client.libraryPage(account: account, query: query, limit: 1).items.first,
                               app.account == account { app.play(item) }
                        }
                    } label: { Label("Shuffle", systemImage: "shuffle") }
                }
                Picker("Sort by", selection: Binding(get: { model.query.sort }, set: { sort in
                    model.query.descending = sort.defaultDescending; model.query.sort = sort
                })) {
                    ForEach(LibraryQuery.Sort.allCases, id: \.self) { Text($0.title).tag($0) }
                }
                if model.query.sort != .random {
                    Picker("Order", selection: $model.query.descending) {
                        Text(model.query.sort == .name ? "A to Z" : "Oldest first").tag(false)
                        Text(model.query.sort == .name ? "Z to A" : "Newest first").tag(true)
                    }
                }
            } label: {
                Label("Sort: \(model.query.sort.title)", systemImage: "arrow.up.arrow.down")
            }
            #if os(tvOS)
            // The system's tvOS menu button filled and lettered itself in the app tint, so its words vanished.
            .buttonStyle(TVActionStyle(prominent: false))
            #endif
            Menu {
                ForEach(LibraryQuery.Filter.allCases, id: \.self) { filter in
                    Toggle(filter.title, isOn: Binding(get: { model.query.filters.contains(filter) }, set: { on in
                        if on { model.query.filters.insert(filter) } else { model.query.filters.remove(filter) }
                    }))
                }
                if !model.genres.isEmpty {
                    Menu("Genres") {
                        ForEach(model.genres, id: \.self) { genre in
                            Toggle(genre, isOn: Binding(get: { model.query.genres.contains(genre) }, set: { on in
                                if on { model.query.genres.insert(genre) } else { model.query.genres.remove(genre) }
                            }))
                        }
                    }
                }
                Picker("Picture quality", selection: $model.query.facets.resolution) {
                    Text("Any quality").tag(nil as LibraryFilters.Resolution?)
                    ForEach([LibraryFilters.Resolution.sd, .hd, .fullHD, .uhd], id: \.self) { Text($0.summary).tag(Optional($0)) }
                }.pickerStyle(.menu)
                if !model.years.isEmpty {
                    Picker("Year", selection: $model.query.facets.year) {
                        Text("Any year").tag(nil as Int?)
                        ForEach(model.years, id: \.self) { Text(String($0)).tag(Optional($0)) }
                    }.pickerStyle(.menu)
                }
                facet("Age rating", model.ratings, $model.query.facets.officialRating)
                facet("Studio", model.studios, $model.query.facets.studio)
                if filtered { Button("Clear filters", action: clear) }
            } label: {
                Label("Filter", systemImage: !filtered ? "line.3.horizontal.decrease.circle" : "line.3.horizontal.decrease.circle.fill")
            }
            #if os(tvOS)
            .buttonStyle(TVActionStyle(prominent: false))
            #endif

        }
    }

    @ViewBuilder private func facet(_ title: String, _ values: [String], _ value: Binding<String?>) -> some View {
        if !values.isEmpty {
            Picker(title, selection: value) {
                Text("Any").tag(nil as String?)
                ForEach(values, id: \.self) { Text($0).tag(Optional($0)) }
            }.pickerStyle(.menu)
        }
    }

    private var activeFilters: some View {
        let names = LibraryQuery.Filter.allCases.filter(model.query.filters.contains).map(\.title) + model.query.genres.sorted() + model.query.facets.constraintKeys.map(model.query.facets.constraintLabel)
        return Text("Showing: " + names.joined(separator: ", "))
            .font(.footnote).foregroundStyle(Theme.muted)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.horizontal, Theme.gutter).padding(.top, 8)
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
                    ArtworkImage(url: app.account.flatMap { app.client?.artworkURL(account: $0, item: item, kind: wide ? .wide : .poster, width: 480) }, placeholderSymbol: item.symbol)
                }
                .overlay(alignment: .topTrailing) { WatchBadge(item: item).padding(6) }
                .overlay(alignment: .bottom) { if item.progress > 0, !item.isWatched { ProgressStrip(value: item.progress).padding(6) } }
                .clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous))
            Text(item.name).font(.footnote.weight(.semibold)).lineLimit(1)
            if let subtitle = item.cardSubtitle { Text(subtitle).font(.caption2).foregroundStyle(Theme.muted).lineLimit(1) }
        }
        .accessibilityElement(children: .combine)
    }
}

struct LetterStrip: View {
    let letters: [String]
    let jump: (String) -> Void
    var body: some View {
        ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 0) {
                ForEach(letters, id: \.self) { letter in
                    Button { jump(letter) } label: {
                        Text(letter).font(.headline).frame(minWidth: 44, minHeight: 44)
                    }.accessibilityLabel("Jump to \(letter)")
                }
            }.padding(.horizontal, Theme.gutter).padding(.vertical, 8)
        }
    }
}
