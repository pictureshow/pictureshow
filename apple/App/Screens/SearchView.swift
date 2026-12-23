// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// Search across the viewer's libraries, grouped by kind, as they type.
struct SearchView: View {
    @EnvironmentObject private var app: AppModel
    @State private var query = ""
    @State private var result: CatalogSearchResult?
    @State private var answered: Request?
    @State private var submitted: Request?
    /// CAT-38: holds while the words change; a kind the new results lack shows everything.
    @State private var type = SearchType.all
    /// What the page offers before anything is typed.
    @State private var offers: [HomeRow] = []

    private struct OffersKey: Equatable { let viewer: String?; let revision: Int }

    private struct Request: Equatable {
        let query: String
        let viewer: String?
    }

    private var request: Request { Request(query: query, viewer: app.account?.key) }
    private var current: CatalogSearchResult? { answered == request ? result : nil }

    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    /// On a phone the field would hide above the shelves until the page is pulled down.
    private var placement: SearchFieldPlacement { width == .compact ? .navigationBarDrawer(displayMode: .always) : .automatic }
    #else
    private let placement = SearchFieldPlacement.automatic
    #endif

    var body: some View {
        RoutedStack(onOpenRootResult: { remember(current) }) { page }
    }

    private var page: some View {
        let request = self.request
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                if query.nilIfBlank == nil {
                    let recent = request.viewer.flatMap { app.recentSearches[$0] } ?? []
                    if !recent.isEmpty { recents(recent) }
                    ForEach(offers) { row in Shelf(title: row.title, items: row.items, wide: row.wide) }
                    if recent.isEmpty, offers.isEmpty {
                        MessageView(symbol: "magnifyingglass", title: "Search your library", message: "Find movies, shows, episodes, collections, people and music.")
                            .padding(.top, 60)
                    }
                } else if let failed = current?.failed {
                    MessageView(symbol: "wifi.exclamationmark", title: "Search didn't work", message: failed)
                } else if let current {
                    if current.isEmpty {
                        MessageView(symbol: "magnifyingglass", title: "No results", message: "Nothing matches “\(query)”.")
                            .padding(.top, 60)
                    } else {
                        if let meant = current.showingFor {
                            Text("No results for “\(query)”. Showing “\(meant)”.")
                                .padding(.horizontal, Theme.gutter)
                        }
                        types(SearchType.among(current.order))
                        ForEach(type.narrowed(current.order), id: \.self) { kind in
                            if let items = current.rows[kind], !items.isEmpty {
                                if kind == .people {
                                    CastShelf(people: items.map { PersonCredit(id: $0.id, name: $0.name) }).environmentObject(app)
                                } else {
                                    // MUS-01: music groups use square covers and open the music screens.
                                    Shelf(title: kind.title, items: items, wide: kind == .episodes, square: kind.isMusic)
                                }
                            }
                        }
                    }
                    // SEERR-07: what Seerr can add, after what the library already has.
                    if !SearchType.among(current.order).contains(type) || type == .all {
                        SeerrOffersShelf(query: current.recentQuery, library: (current.rows[.movies] ?? []) + (current.rows[.shows] ?? []))
                    }
                }
            }
            .padding(.vertical, 20)
        }
        .pageBackground()
        .navigationTitle("Search")
        .searchable(text: $query, placement: placement, prompt: "Movies, shows, people, music")
        .onSubmit(of: .search) {
            if let current { remember(current) } else { submitted = request }
        }
        .task(id: request) { await search(request) }
        .task(id: OffersKey(viewer: app.account?.key, revision: app.catalogRevision)) {
            guard let account = app.account, let client = app.client else { offers = []; return }
            let found = await client.searchSuggestions(account: account, leavingOut: Set(app.homeLayout.putAway.keys).union(app.homeLayout.hiddenSeries))
            if !Task.isCancelled { offers = found }
        }
    }

    @ViewBuilder private func recents(_ words: [String]) -> some View {
        let clear: () -> Void = { if let key = request.viewer { app.clearRecentSearches(for: key) } }
        VStack(alignment: .leading, spacing: 6) {
            #if os(tvOS)
            SectionHeader(title: "Recent searches").padding(.horizontal, Theme.gutter)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 20) {
                    ForEach(words, id: \.self) { word in Button(word) { query = word } }
                    Button("Clear") { clear() }.accessibilityLabel("Clear recent searches")
                }
                .buttonStyle(TVChipStyle())
                .padding(.horizontal, Theme.gutter).padding(.vertical, 16)
            }
            .scrollClipDisabled()
            .focusSection()
            #else
            HStack {
                SectionHeader(title: "Recent searches")
                Spacer()
                Button("Clear") { clear() }.font(.subheadline.weight(.semibold)).tint(Theme.accent).accessibilityLabel("Clear recent searches")
            }
            ForEach(words, id: \.self) { word in
                Button { query = word } label: {
                    HStack(spacing: 12) {
                        Image(systemName: "clock").foregroundStyle(Theme.muted).accessibilityHidden(true)
                        Text(word).lineLimit(1)
                        Spacer(minLength: 0)
                    }
                    .frame(minHeight: 44).contentShape(Rectangle())
                }
                .buttonStyle(.plain)
            }
            #endif
        }
        #if os(iOS)
        .padding(.horizontal, Theme.gutter)
        #endif
    }

    @ViewBuilder private func types(_ types: [SearchType]) -> some View {
        if !types.isEmpty {
            let open = types.contains(type) ? type : .all
            #if os(tvOS)
            TVTabs(tabs: types.map { ($0, $0.rawValue) }, open: open) { type = $0 }
                .padding(.horizontal, Theme.gutter)
            #else
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(types, id: \.self) { kind in
                        Button { type = kind } label: { LibraryChip(text: kind.rawValue, symbol: nil, on: kind == open) }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(kind == open ? .isSelected : [])
                    }
                }
                .padding(.horizontal, Theme.gutter)
            }
            #endif
        }
    }

    private func remember(_ result: CatalogSearchResult?) {
        guard let words = result?.recentQuery, let key = request.viewer else { return }
        app.recordSearch(words, for: key)
    }

    private func search(_ request: Request) async {
        guard !Task.isCancelled, self.request == request else { return }
        result = nil
        answered = nil
        if submitted != request { submitted = nil }
        guard let account = app.account, account.key == request.viewer, let client = app.client,
              request.query.nilIfBlank != nil else { return }
        do {
            try await Task.sleep(for: .milliseconds(300))
            let found = try await client.catalogSearch(account: account, query: request.query)
            guard !Task.isCancelled, self.request == request else { return }
            result = found
            answered = request
            if submitted == request {
                remember(found)
                submitted = nil
            }
        } catch { return }
    }
}
