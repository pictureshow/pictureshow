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

    private struct Request: Equatable {
        let query: String
        let viewer: String?
    }

    private var request: Request { Request(query: query, viewer: app.account?.key) }
    private var current: CatalogSearchResult? { answered == request ? result : nil }

    var body: some View {
        RoutedStack(onOpenRootResult: { remember(current) }) { page }
    }

    private var page: some View {
        let request = self.request
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                if query.nilIfBlank == nil {
                    MessageView(symbol: "magnifyingglass", title: "Search your library", message: "Find movies, shows, episodes, collections, people and music.")
                        .padding(.top, 60)
                    if let key = request.viewer, let recent = app.recentSearches[key], !recent.isEmpty {
                        VStack(alignment: .leading) {
                            SectionHeader(title: "Recent searches")
                            ForEach(recent, id: \.self) { words in Button(words) { query = words } }
                            Button("Clear recent searches") { app.clearRecentSearches(for: key) }
                        }
                        .padding(.horizontal, Theme.gutter)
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
                        ForEach(SearchKind.allCases, id: \.self) { kind in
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
                    SeerrOffersShelf(query: current.recentQuery, library: (current.rows[.movies] ?? []) + (current.rows[.shows] ?? []))
                }
            }
            .padding(.vertical, 20)
        }
        .pageBackground()
        .navigationTitle("Search")
        .searchable(text: $query, prompt: "Movies, shows, people, music")
        .onSubmit(of: .search) {
            if let current { remember(current) } else { submitted = request }
        }
        .task(id: request) { await search(request) }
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
