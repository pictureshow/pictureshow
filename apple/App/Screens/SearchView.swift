// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import PictureshowCore

/// Only a search that takes a while shows the shapes of what is coming; between two letters nothing flashes.
private struct SearchWait: View {
    @State private var late = false
    var body: some View {
        Group { if late { LoadingShapes(page: .shelves) } else { Color.clear } }.frame(height: Theme.posterWidth * 4)
            .task { try? await Task.sleep(for: .milliseconds(450)); late = !Task.isCancelled }
    }
}

/// Over what was found before, when the next answer takes a while.
private struct SearchGoesOn: View {
    @State private var late = false
    var body: some View {
        ZStack {
            if late {
                ProgressView().padding(platformValue(tv: 16, touch: 10)).background(.regularMaterial, in: Circle())
                    .padding(.trailing, Theme.gutter).padding(.top, platformValue(tv: 0, touch: 8)).transition(.opacity)
                    .accessibilityLabel(tr("Searching…"))
            }
        }
        .allowsHitTesting(false)
        .task { try? await Task.sleep(for: .milliseconds(450)); withAnimation { late = !Task.isCancelled } }
    }
}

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
        var turn = 0
    }
    @State private var turn = 0
    /// The turn of an answer that has only come in part.
    private static let goingOn = -1
    @MainActor private final class Parts { var latest: CatalogSearchResult?; var late = false }

    private var request: Request { Request(query: query, viewer: app.account?.key, turn: turn) }
    private var typed: Bool { CatalogRules.normalizedSearch(query).count >= 2 }
    /// CAT-38: what was found stays, and opens, until the next answer is here.
    private var current: CatalogSearchResult? { typed && answered?.viewer == request.viewer ? result : nil }
    private var searching: Bool { typed && answered != request }

    #if os(iOS)
    @Environment(\.horizontalSizeClass) private var width
    /// On a phone the field would hide above the shelves until the page is pulled down.
    private var placement: SearchFieldPlacement { width == .compact ? .navigationBarDrawer(displayMode: .always) : .automatic }
    #else
    private let placement = SearchFieldPlacement.automatic
    #endif

    var body: some View {
        // Over an answer that is still coming stands what the words before had found: those words aren't what was looked for.
        RoutedStack(onOpenRootResult: { if answered?.turn != Self.goingOn { remember(current) } }) { page }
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
                        MessageView(symbol: "magnifyingglass", title: tr("Search your library"), message: tr("Find movies, shows, episodes, collections, people and music."))
                            .padding(.top, 60)
                    }
                } else if searching, current?.isEmpty != false || current?.failed != nil {
                    SearchWait()
                } else if let failed = current?.failed {
                    MessageView(symbol: "wifi.exclamationmark", title: tr("Search didn't work"), message: failed, actionTitle: tr("Try again")) { turn += 1 }
                        .padding(.top, 60)
                } else if let current {
                    if current.isEmpty {
                        MessageView(symbol: "magnifyingglass", title: tr("No results for “{term}”", ["term": query]), message: tr("Check the spelling, or try an actor's name."))
                            .padding(.top, 60)
                    } else {
                        if let meant = current.showingFor {
                            Text(tr("No results for “{typed}”. Showing “{meant}”.", ["typed": answered?.query ?? query, "meant": meant]))
                                .padding(.horizontal, Theme.gutter)
                        }
                        types(SearchType.among(current.order))
                        ForEach(type.narrowed(current.order), id: \.self) { kind in
                            if let items = current.rows[kind], !items.isEmpty {
                                if kind == .people {
                                    CastShelf(people: items.map { PersonCredit(id: $0.id, name: $0.name) }).environmentObject(app)
                                } else {
                                    // MUS-01: music groups and playlists use square covers.
                                    Shelf(title: Self.title(for: kind), items: items, wide: kind == .episodes, square: kind.isMusic || kind == .playlists)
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
        .overlay(alignment: .topTrailing) { if searching, current?.isEmpty == false { SearchGoesOn().id(request.query) } }
        .pageBackground()
        #if os(iOS)
        .navigationTitle(tr("Search")) // On a TV the tab above says it, and the title would take a fifth of the page.
        #endif
        .searchable(text: $query, placement: placement, prompt: tr("Films, shows, people, music"))
        .onSubmit(of: .search) {
            if !searching { remember(current) } else { submitted = request }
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
            SectionHeader(title: tr("Recent searches")).padding(.horizontal, Theme.gutter)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 20) {
                    ForEach(words, id: \.self) { word in Button(word) { query = word } }
                    // For translators: a button after the recent searches: forget them all.
                    Button(tr("Clear")) { clear() }
                        .accessibilityLabel(tr("Clear recent searches"))
                }
                .buttonStyle(TVChipStyle())
                .padding(.horizontal, Theme.gutter).padding(.vertical, 16)
            }
            .scrollClipDisabled()
            .focusSection()
            #else
            HStack {
                SectionHeader(title: tr("Recent searches"))
                Spacer()
                // For translators: a button after the recent searches: forget them all.
                Button(tr("Clear")) { clear() }
                    .look(.cardTitle).tint(Theme.text).accessibilityLabel(tr("Clear recent searches"))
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
            TVTabs(tabs: types.map { ($0, Self.label(for: $0)) }, open: open) { type = $0 }
                .padding(.horizontal, Theme.gutter)
            #else
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: 8) {
                    ForEach(types, id: \.self) { kind in
                        Button { type = kind } label: { LibraryChip(text: Self.label(for: kind), symbol: nil, on: kind == open) }
                            .buttonStyle(.plain)
                            .accessibilityAddTraits(kind == open ? .isSelected : [])
                    }
                }
                .padding(.horizontal, Theme.gutter)
            }
            #endif
        }
    }

    private static func label(for type: SearchType) -> String {
        switch type {
        // For translators: search results of every kind.
        case .all: return trIn("titles", "All")
        case .movies: return tr("Movies")
        // For translators: series on television, a heading over them.
        case .shows: return tr("Shows")
        case .episodes: return tr("Episodes")
        case .people: return tr("People")
        case .playlists: return tr("Playlists")
        case .music: return tr("Music")
        }
    }

    private static func title(for kind: SearchKind) -> String {
        switch kind {
        case .movies: return tr("Movies")
        // For translators: series on television, a heading over them.
        case .shows: return tr("Shows")
        case .episodes: return tr("Episodes")
        case .people: return tr("People")
        case .collections: return tr("Collections")
        case .playlists: return tr("Playlists")
        case .albums: return tr("Albums")
        case .artists: return tr("Artists")
        case .songs: return tr("Songs")
        }
    }

    private func remember(_ result: CatalogSearchResult?) {
        guard let words = result?.recentQuery, let key = request.viewer else { return }
        app.recordSearch(words, for: key)
    }

    @MainActor private func search(_ request: Request) async {
        guard !Task.isCancelled, self.request == request else { return }
        if !typed || answered?.viewer != request.viewer { result = nil; answered = nil }
        if submitted != request { submitted = nil }
        guard let account = app.account, account.key == request.viewer, let client = app.client,
              request.query.nilIfBlank != nil else { return }
        do {
            try await Task.sleep(for: .milliseconds(300))
            let before = result, parts = Parts()
            func show() {
                // A quick answer comes in one piece; a slow one kind by kind, over what was found before.
                guard parts.late, let part = parts.latest, !part.isEmpty, app.account?.key == request.viewer, self.request == request else { return }
                result = part.over(before)
                var going = request; going.turn = Self.goingOn
                answered = going
            }
            let clock = Task { try await Task.sleep(for: .milliseconds(600)); parts.late = true; show() }
            defer { clock.cancel(); parts.latest = nil }
            let found = try await client.catalogSearch(account: account, query: request.query) { part in
                await MainActor.run { parts.latest = part; show() }
            }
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
