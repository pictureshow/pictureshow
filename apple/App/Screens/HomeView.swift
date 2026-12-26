// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import SwiftUI
import Combine
import PictureshowCore

/// Loads something from the viewer's server, keeping the last good value while refreshing.
@MainActor final class Loader<Value>: ObservableObject {
    enum Phase { case loading, loaded(Value), failed(String) }
    @Published private(set) var phase: Phase = .loading
    var value: Value? { if case .loaded(let v) = phase { return v }; return nil }

    private var latestLoad = UUID()
    @Published private(set) var reading = false

    func publish(_ value: Value) { phase = .loaded(value) }

    func load(app: AppModel, discardFailedValue: Bool = false, preserveError: Bool = false, _ work: @escaping (Account, JellyfinClient) async throws -> Value) async {
        guard let account = app.account, let client = app.client else { return }
        let request = UUID()
        latestLoad = request
        reading = true
        defer { if latestLoad == request { reading = false } }
        if value == nil && !preserveError { phase = .loading }
        do {
            let result = try await work(account, client)
            guard latestLoad == request, !Task.isCancelled, app.account == account else { return }
            phase = .loaded(result)
        } catch is CancellationError {
        } catch ClientError.invalidCredentials {
            app.expire(account)
        } catch {
            guard latestLoad == request, !Task.isCancelled, app.account == account else { return }
            if discardFailedValue || value == nil { phase = .failed(error.localizedDescription) }
        }
    }
}

/// Preserve the same focusable control across a failed retry, including while
/// the first shelves are still in flight. Disabling it hands focus to the rail.
struct PageRetryNotice: View {
    @EnvironmentObject private var app: AppModel
    let message: String
    let downloads: Bool
    let reading: Bool
    let retry: () -> Void
    #if os(tvOS)
    @FocusState private var focused: Bool
    #endif
    /// AUTH-25: a reinstalled server is a new one, and this one's sign-in can't come back.
    private var replaced: Server? { (app.account?.server).flatMap { SignInGate.strangerAnswers(for: $0) ? $0 : nil } }

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            Text(message).look(.body).fixedSize(horizontal: false, vertical: true)
            if replaced != nil {
                Text(tr("Did you reinstall your server? Add it as a new one.")).look(.body).foregroundStyle(Theme.muted).fixedSize(horizontal: false, vertical: true)
            }
            WrappingRow(spacing: 24, lineSpacing: 12) {
                if downloads {
                    Button(tr("Watch downloads")) { app.showingDownloads = true }
                }
                Button(reading ? tr("Retrying…") : tr("Retry")) {
                    if !reading { retry() }
                }
                #if os(tvOS)
                .buttonStyle(TVActionStyle())
                .focused($focused)
                #endif
                if let replaced {
                    Button(tr("Add this server")) { app.addServer(at: replaced.url) }
                        #if os(tvOS)
                        .buttonStyle(TVActionStyle())
                        #endif
                }
            }
        }
        .padding(.horizontal, Theme.gutter).padding(.vertical, 18)
        .frame(maxWidth: .infinity, alignment: .leading)
        #if os(tvOS)
        .focusSection()
        .task(id: reading) { await Task.yield(); focused = true }
        #endif
    }
}

struct HomeView: View {
    @EnvironmentObject private var app: AppModel
    @StateObject private var home = Loader<HomeContent>()
    @Environment(\.scenePhase) private var scenePhase
    @State private var retry = HomeReachRetry()
    @State private var unreachable = false
    @StateObject private var reach = PageReach()
    @State private var seenFirst: String?
    @State private var watchingReset = 0
    @State private var browsedRow: HomeRow?
    @State private var returning = false
    @State private var focusedTitle: MediaItem?
    #if os(tvOS)
    /// HOME-29: the picture, the lettering and the words at the top change together.
    @State private var hero = HeroSwitch()
    @StateObject private var music = HomeMusic()
    #endif
    @State private var generation = UUID()
    @State private var focusedShelf: String?
    @State private var firstLoadSettled = false
    @State private var initialFocusSent = false
    /// HOME-31: the last Home was looked for, and it is what stands here until every read has answered.
    @State private var keptRead = false
    @State private var showingKept = false
    @AppStorage(LookSettings.backdrops) private var backdrops = true
    var layoutReady: (HomePreferences, [MediaItem]) -> Void = { _, _ in }
    var openLibraries: () -> Void = {}

    var body: some View {
        VStack(spacing: 0) {
            if let message = problem {
                PageRetryNotice(message: message, downloads: unreachable && app.downloads.hasReady(app.account),
                                reading: home.reading) { Task { await reload(refresh: true, retrying: true) } }
            }
            switch home.phase {
            case .loading:
                // For a moment nothing: the last Home is being read.
                if keptRead { LoadingShapes(page: .home) } else { Color.clear.frame(maxWidth: .infinity, maxHeight: .infinity) }
            case .failed: EmptyView()
            case .loaded(let content):
                if !content.rows.isEmpty {
                    rows(content)
                } else if problem == nil {
                    MessageView(symbol: "film.stack", title: tr("Nothing here yet"), message: tr("Your libraries are empty, or this account can't see any of them."))
                }
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .pageBackground()
        #if os(iOS)
        .navigationTitle("").navigationBarTitleDisplayMode(.inline)
        .toolbar { ToolbarItemGroup(placement: .topBarTrailing) { DevicesButton(remote: app.remote, sync: app.syncPlay); AccountMenu() } }
        #endif
        .task(id: app.catalogRevision) { await openKept(); await reload() }
        // A card taken out leaves at once, also while the viewer is along its row.
        .onChange(of: app.takenOut) {
            browsedRow = nil
            // Nor does it stay at the top, where another row still has the title.
            if let focusedTitle, app.isTakenOut(focusedTitle) { self.focusedTitle = nil }
        }
        .onChange(of: focusedShelf) { _, id in
            if let browsedRow, browsedRow.id != id { leaveRow() }
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active, firstLoadSettled, app.player == nil { Task { await reload(refresh: true) } }
        }
        .onChange(of: app.player?.id) { _, id in
            if id != nil { returning = true }
            else { Task { await reload(refresh: true) } }
        }
        .task(id: unreachable) {
            guard unreachable, let account = app.account, let client = app.client else { return reach.forget() }
            _ = await reach.look(app, account, client)
        }
        .task(id: [scenePhase == .active, unreachable, app.player == nil, app.editingHome, app.showsScreensaver]) {
            guard let account = app.account, let client = app.client else { return }
            try? await retry.run(inFront: scenePhase == .active && app.player == nil && !app.editingHome && !app.showsScreensaver,
                                 unreachable: unreachable) {
                await reach.look(app, account, client)
            } retry: {
                guard !home.reading, !app.editingHome, app.account == account else { return }
                await Task { await reload(refresh: true, retrying: true) }.value
            }
        }
        .refreshable { await reload(refresh: true) }
        #if os(iOS)
        .onReceive(app.downloads.networkChanges.debounce(for: .milliseconds(300), scheduler: RunLoop.main)) { Task { await reload() } }
        #endif
    }

    private var problem: String? {
        if unreachable {
            return reach.notice(app, hasContent: home.value?.rows.isEmpty == false).text
        }
        if case .failed(let message) = home.phase { return message }
        return home.value?.warnings.first
    }

    /// The Home this viewer saw last, on screen while the server is asked as usual.
    private func openKept() async {
        guard !keptRead, let account = app.account else { return }
        if home.value == nil, let kept = await app.readKeptHome(account), app.account == account, home.value == nil {
            let content = HomeContent(rows: kept.rows, warnings: [], evidence: kept.evidence)
            if let live = kept.liveTV, app.liveTVAnswered != account.key { app.liveTVOffered = live }
            showingKept = true
            home.publish(content)
            let layout = app.homeLayouts[account.key] ?? .init()
            if app.homeLayouts[account.key] != nil { layoutReady(layout, kept.rows.first(where: \.library)?.items ?? []) }
            seenFirst = content.visibleRows(preferences: layout).first { ["watching", "resume"].contains($0.id) }?.items.first?.id
        }
        keptRead = true
    }

    private func reload(refresh: Bool = false, retrying: Bool = false) async {
        guard !app.editingHome, !retrying || !home.reading else { return }
        let request = UUID()
        generation = request
        await home.load(app: app, discardFailedValue: true, preserveError: problem != nil) { account, client in
            let prior = home.value
            var content: HomeContent
            do {
                content = try await client.homeContent(account: account, preferences: app.homeLayouts[account.key] ?? .init(), catalogRevision: app.catalogRevision, refresh: refresh, loadPreferences: {
                    await app.loadHomeLayout(account: account, client: client)
                    try Task.checkCancellation()
                    guard generation == request, app.account == account else { throw CancellationError() }
                    return app.homeLayouts[account.key] ?? .init()
                }) { snapshot in
                    guard generation == request, app.account == account, !Task.isCancelled else { return }
                    let layout = app.homeLayouts[account.key] ?? .init()
                    let rows = snapshot.visibleRows(preferences: layout)
                    if app.homeLayouts[account.key] != nil, snapshot.confirmedLibraries {
                        layoutReady(layout, snapshot.rows.first(where: { $0.library })?.items ?? [])
                    }
                    if !firstLoadSettled && !showingKept && problem == nil && !rows.isEmpty {
                        let old = prior.map { $0.visibleRows(preferences: layout) } ?? []
                        if rows.starts(with: old, by: { $0.id == $1.id }) || snapshot.pending.isEmpty { home.publish(snapshot) }
                    }
                }
            } catch ClientError.network {
                guard generation == request else { throw CancellationError() }
                unreachable = true
                guard let prior, firstLoadSettled || showingKept else { throw ClientError.network }
                return prior
            } catch {
                guard generation == request, !Task.isCancelled else { throw CancellationError() }
                unreachable = false
                throw error
            }
            guard generation == request, app.account == account, !Task.isCancelled else { throw CancellationError() }
            let recovering = problem != nil
            unreachable = !content.unavailable.isEmpty
            content = content.restoringUnavailable(from: prior)
            if recovering && !unreachable && content.warnings.isEmpty {
                let restored = content.visibleRows(preferences: app.homeLayout)
                if !restored.contains(where: { $0.id == focusedShelf }) { focusedShelf = nil }
                initialFocusSent = false
            }
            let replacesKept = showingKept
            if !replacesKept { home.publish(content); firstLoadSettled = true }
            let layout = app.homeLayouts[account.key] ?? .init()
            if (layout.mergeWatching && !layout.hidden.contains("watching")) || !layout.putAway.isEmpty {
                content.evidence = try await client.watchingEvidence(rows: content.rows, account: account, showWatched: content.evidence.showWatched)
            }
            guard generation == request, app.account == account else { throw CancellationError() }
            home.publish(content)
            firstLoadSettled = true; showingKept = false
            let watching = content.visibleRows(preferences: layout).first { ["watching", "resume"].contains($0.id) }
            let again = Catalog.showsWatchedAgain(rows: content.rows, preferences: layout, evidence: content.evidence)
            if !again.isEmpty { Task { await app.forgetPutAway(again) } }
            #if os(tvOS)
            if app.player == nil { WatchingShelf.publish(watching?.items ?? [], account: account, app: app) }
            #endif
            if app.player == nil {
                if returning || watching?.id != browsedRow?.id { browsedRow = nil }
                if let watching { placeWatching(watching) }
                else { seenFirst = nil }
                returning = false
            }
            let suggestions = await client.recommendations(account: account, preferences: layout,
                resume: content.rows.first { $0.id == "resume" }?.items ?? [],
                next: content.rows.first { $0.id == "nextup" }?.items ?? [])
            guard generation == request, app.account == account else { throw CancellationError() }
            let duplicates = Catalog.homeDuplicateIds(rows: content.rows)
            let libraries = content.rows.filter(\.library).flatMap(\.items)
            var names: [String: String] = [:]
            for item in content.rows.filter({ !$0.library }).flatMap(\.items) where duplicates.contains(item.id) && names[item.id] == nil {
                if let ancestors = try? await client.ancestors(account: account, itemID: item.id),
                   let library = ancestors.first(where: { ancestor in libraries.contains { $0.id == ancestor.id } }) {
                    names[item.id] = library.name
                }
            }
            let rows = content.rows.map { row in
                HomeRow(id: row.id, title: row.title, items: row.items, library: row.library, wide: row.wide,
                        captions: row.captions, libraryNames: names.filter { id, _ in row.items.contains { $0.id == id } })
            }
            guard generation == request else { throw CancellationError() }
            let whole = HomeContent(rows: rows + suggestions, warnings: content.warnings, evidence: content.evidence)
            if !unreachable, content.warnings.isEmpty { app.keepHome(whole, layout: layout, for: account) }
            return whole
        }
    }

    // Retain the visible cards while someone is moving along them. The server may
    // have sent several updates by the time they move to the next row.
    private func leaveRow() {
        guard let previous = browsedRow, app.player == nil else { return }
        browsedRow = nil
        if let latest = home.value?.visibleRows(preferences: app.homeLayout).first(where: { $0.id == previous.id }) {
            placeWatching(latest)
        }
    }

    private func placeWatching(_ watching: HomeRow) {
        let ids = watching.items.map(\.id)
        let along = browsedRow?.id == watching.id
        let place = Catalog.watchingPlace(seenFirst: seenFirst, ids: ids, savedID: focusedTitle?.id,
                                          savedIndex: 0, along: along)
        if place.fromStart {
            watchingReset += 1
            if focusedShelf == watching.id || focusedShelf == nil {
                focusedTitle = watching.items.first
                initialFocusSent = false
            }
        }
        if !along { seenFirst = ids.first }
    }

    #if os(tvOS)
    /// Waits until the remote rests on a card, gets its pictures, and only then changes the top.
    private func follow(_ item: MediaItem) async {
        func now() -> Int64 { Int64(ProcessInfo.processInfo.systemUptime * 1000) }
        hero.focus(item, nowMillis: now())
        while hero.pending != nil {
            guard let wake = hero.nextWakeMillis(nowMillis: now()) else { return }
            try? await Task.sleep(for: .milliseconds(max(1, wake - now())))
            guard !Task.isCancelled else { return }
            hero.tick(nowMillis: now())
            let wanted = hero.wantedArt(nowMillis: now())
            guard hero.pending != nil, !wanted.isEmpty, let account = app.account, let client = app.client else { continue }
            for art in wanted {
                Task { @MainActor in
                    if art == item.heroBackdrop {
                        if backdrops, let url = HomeHero.picture(item, app: app) { _ = await ArtworkLoader.shared.image(url, account: account, client: client) }
                    } else { await TitleLogo.prepare(item, account: account, client: client) }
                    if hero.pending?.id == item.id { hero.artSettled(art, nowMillis: now()) }
                }
            }
        }
    }
    #endif

    private func rows(_ content: HomeContent) -> some View {
        let named = content.rows.reduce(into: [String: String]()) { $0.merge($1.libraryNames) { first, _ in first } }
        let titles = content.visibleRows(preferences: app.homeLayout).compactMap { row -> HomeRow? in
            if let browsedRow, browsedRow.id == row.id { return browsedRow }
            // A removed card leaves at once, not when Home has been read again.
            let items = ["watching", "resume"].contains(row.id) ? row.items.filter { !app.isTakenOut($0) } : row.items
            if items.isEmpty, !row.items.isEmpty { return nil }
            return HomeRow(id: row.id, title: row.title, items: items, library: row.library, wide: row.wide,
                    captions: row.captions, libraryNames: named)
        }
        #if os(tvOS)
        // A row the viewer is along keeps the cards it had, the song's too.
        let rows = titles.contains { $0.items.contains { $0.id == HomeSong.id } } ? titles : music.song?.joined(to: titles) ?? titles
        // A face in a row has no picture for the top: the title before it stays.
        let current = (focusedTitle?.type == "Person" ? hero.shown : focusedTitle).flatMap { title in rows.lazy.flatMap(\.items).first { $0.id == title.id } }
            ?? rows.first(where: { !$0.library })?.items.first
        // One that left Home can't stay at its top.
        let featured = hero.shown.flatMap { title in current?.id == title.id ? current : rows.lazy.flatMap(\.items).first { $0.id == title.id } } ?? current
        #else
        let rows = titles
        // The first of Continue watching, else the newest film; its own row goes on from the next one.
        let top = rows.first { ["watching", "resume"].contains($0.id) && !$0.items.isEmpty }
        let featured = top?.items.first ?? rows.first { $0.id.hasPrefix("latest:") && $0.items.first?.type == "Movie" }?.items.first
            ?? rows.first { !$0.library }?.items.first
        #endif
        #if os(tvOS)
        return VStack(spacing: 44) {
            if problem == nil, let featured {
                if featured.id == HomeSong.id { if let song = music.song { HomeSongHero(song: song) } } else { HomeHero(item: featured) }
            }
            GeometryReader { viewport in
                ScrollViewReader { proxy in
                    ScrollView {
                        LazyVStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                            SyncStayBanner(sync: app.syncPlay)
                            ForEach(rows) { row in
                                shelf(row, content: content, first: row.id == rows.first?.id)
                                    .frame(minHeight: row.id == rows.last?.id ? viewport.size.height : nil, alignment: .top)
                                    .id(row.id)
                            }
                            homeFooter(content)
                        }
                    }
                    .onChange(of: focusedShelf) { _, id in if let id { proxy.scrollTo(id, anchor: .top) } }
                }
            }
        }
        .overlay(alignment: .topTrailing) {
            CornerClock()
        }
        .background {
            ZStack {
                PageBackdrop(url: problem == nil && backdrops ? featured.flatMap { HomeHero.picture($0, app: app) } : nil, shade: .home, patience: 100)
                if problem == nil, backdrops, featured?.id == HomeSong.id, let song = music.song, song.photo == nil { HomeSongWash(art: song.card.art) }
            }
            .ignoresSafeArea()
        }
        .environment(\.homeSong, music.song)
        .task { music.follow(app) }
        // Taken off Home, it leaves at once, also while the viewer is along its row.
        .onChange(of: music.song == nil) { _, gone in
            guard gone else { return }
            if let row = browsedRow { browsedRow = HomeRow(id: row.id, title: row.title, items: row.items.filter { $0.id != HomeSong.id }, library: row.library, wide: row.wide, captions: row.captions, libraryNames: row.libraryNames) }
            if focusedTitle?.id == HomeSong.id { focusedTitle = nil }
        }
        .task(id: current?.id) { if let current { await follow(current) } }
        .ignoresSafeArea(edges: .top)
        #else
        return ScrollView {
            LazyVStack(alignment: .leading, spacing: Theme.shelfSpacing) {
                if problem == nil, let featured { HomeHero(item: featured) }
                SyncStayBanner(sync: app.syncPlay)
                ForEach(rows) { row in
                    let rest = problem == nil && row.id == top?.id ? Array(row.items.dropFirst()) : row.items
                    if !rest.isEmpty || row.items.isEmpty {
                        shelf(HomeRow(id: row.id, title: row.title, items: rest, library: row.library, wide: row.wide, captions: row.captions, libraryNames: row.libraryNames), content: content, first: false)
                    }
                }
                homeFooter(content)
            }.padding(.bottom, 40)
        }
        .ignoresSafeArea(edges: problem == nil && backdrops ? .top : [])
        #endif
    }

    @ViewBuilder private func shelf(_ row: HomeRow, content: HomeContent, first: Bool) -> some View {
        if row.library {
            LibraryShelf(libraries: row.items, openLibraries: openLibraries, initialFocus: first && focusedShelf == nil && problem == nil && !initialFocusSent) {
                focusedShelf = row.id; initialFocusSent = true
            }
        } else {
            let library = row.id.hasPrefix("latest:") ? content.rows.first(where: { $0.library })?.items.first(where: { "latest:" + $0.id == row.id }) : nil
            let captions = row.items.reduce(into: row.captions) { $0[$1.id] = Catalog.homeCardCaption(row: row.id, item: $1, caption: row.captions[$1.id]) }
            Shelf(title: row.title, items: row.items, wide: row.wide, captions: captions, libraryNames: row.libraryNames,
                  isHome: true, square: row.id.hasPrefix("music:"), headingRoute: library?.route,
                  initialFocus: (focusedShelf == nil ? first : row.id == focusedShelf) && problem == nil && !initialFocusSent,
                  restoredFocus: focusedShelf == row.id ? focusedTitle?.id : nil,
                  onFocusItem: { item in
                      focusedTitle = item; focusedShelf = row.id; initialFocusSent = true
                      if ["watching", "resume"].contains(row.id) {
                          if item.id == row.items.first?.id { leaveRow() }
                          else { browsedRow = row }
                      }
                  }, onBrowse: { along in
                      guard ["watching", "resume"].contains(row.id) else { return }
                      if along { browsedRow = row } else { leaveRow() }
                  })
                .id(["watching", "resume"].contains(row.id) ? row.id + String(watchingReset) : row.id)
                .environment(\.inContinueWatching, ["watching", "resume", "nextup"].contains(row.id))
        }
    }

    private func homeFooter(_ content: HomeContent) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack {
            // For translators: a button: choose which rows the Home page has, and their order.
            NavigationLink(tr("Edit Home")) { HomeEditor().modifier(MiniPlayerClearance()) }
            AccountMenu()
            }
        }.padding(.horizontal, Theme.gutter)
    }


}

/// The title at the top of Home, over its own picture. On Apple TV it is the one the remote is on.
struct HomeHero: View {
    @EnvironmentObject private var app: AppModel
    @Environment(\.dynamicTypeSize) private var textSize
    let item: MediaItem
    @State private var full: MediaItem?
    @AppStorage(LookSettings.backdrops) private var backdrops = true
    #if os(iOS)
    @Environment(\.verticalSizeClass) private var height
    @Environment(\.horizontalSizeClass) private var width
    /// A phone on its side: the title and its button fit above the tab bar.
    private var low: Bool { height == .compact }
    private var tablet: Bool { width == .regular && height == .regular }
    /// Where the title's lettering stands.
    private var foot: CGFloat { backdrops ? (low ? 150 : tablet ? 330 : 372) : 120 }
    #endif
    private var shown: MediaItem { full?.id == item.id ? (full ?? item) : item }

    var body: some View {
        words
            // Read again once it was watched further, marked or taken out.
            .task(id: "\(item.id) \(item.userData.playbackPositionTicks) \(item.userData.played) \(app.isTakenOut(item))") {
                guard let account = app.account, let client = app.client else { return }
                let detail = try? await client.item(account: account, id: item.id)
                guard !Task.isCancelled, app.account == account else { return }
                full = detail
            }
    }

    private var name: String { shown.type == "Episode" ? (shown.seriesName ?? shown.displayEpisodeTitle) : shown.displayEpisodeTitle }

    @ViewBuilder private var facts: some View {
        let facts = shown.heroFacts(nowMillis: Int64(Date().timeIntervalSince1970 * 1000))
        if shown.showsHomeFacts(facts) {
            let values = [facts.year.map(String.init), Format.remaining(shown) ?? facts.runtime, facts.officialRating,
                          facts.communityRating.map { "★ " + decimal($0, places: 1, fixed: true) }].compactMap { $0 }
            if !values.isEmpty { Text(Format.facts(values)).look(.facts).foregroundStyle(Theme.text).lineLimit(textSize.isAccessibilitySize ? 3 : 1) }
        }
    }

    #if os(tvOS)
    /// The whole stands on the shelf under it: a title without a summary leaves its room above, not a hole.
    private var words: some View {
        VStack(alignment: .leading, spacing: 0) {
            TitleLogo(item: shown, fallback: name, fit: DesignTokens.homeLogo.within(130), named: true)
            if shown.type == "Episode" {
                Text([Format.episode(shown).nilIfBlank, shown.displayEpisodeTitle].compactMap { $0 }.joined(separator: " · ")).look(.button).lineLimit(1).padding(.top, 16)
            }
            facts.padding(.top, shown.type == "Episode" ? 8 : 20)
            if let overview = shown.homeSummary {
                Text(overview).look(.body).foregroundStyle(Theme.text).lineLimit(shown.type == "Episode" ? 1 : 2)
                    .frame(maxWidth: 800, alignment: .leading).padding(.top, 12)
            }
        }
        .padding(.horizontal, Theme.gutter)
        .frame(maxWidth: .infinity, minHeight: 428, maxHeight: 428, alignment: .bottomLeading)
    }
    #else
    private var words: some View {
        VStack(alignment: .leading, spacing: 0) {
            TitleLogo(item: shown, fallback: name, fit: tablet ? DesignTokens.wideLogo : low ? DesignTokens.logo.within(64) : DesignTokens.logo)
                .frame(maxWidth: .infinity, minHeight: foot, alignment: .bottomLeading)
            VStack(alignment: .leading, spacing: 12) {
                if shown.type == "Episode" {
                    Text([Format.episode(shown).nilIfBlank, shown.displayEpisodeTitle].compactMap { $0 }.joined(separator: " · ")).look(.button).lineLimit(2)
                }
                facts
                if tablet, let overview = shown.homeSummary {
                    Text(overview).look(.body).foregroundStyle(Theme.muted).lineLimit(2).frame(maxWidth: 560, alignment: .leading)
                }
                // Side by side the largest letters broke each word in two.
                let line = textSize.isAccessibilitySize ? AnyLayout(VStackLayout(alignment: .leading, spacing: 12)) : AnyLayout(HStackLayout(spacing: 12))
                line {
                    if CatalogPresentation.offersPlayback(shown) {
                        Button { app.play(shown) } label: {
                            let label = shown.userData.playbackPositionTicks > 0 ? tr("Resume") : tr("Play")
                            Label(label, systemImage: "play.fill").frame(maxWidth: tablet || low ? nil : .infinity).frame(minWidth: tablet ? 150 : nil)
                        }
                        .primaryAction()
                    }
                    NavigationLink(value: shown.route) { Text(tr("Details")) }.secondaryAction().contextMenu { menu }
                }
                .padding(.top, 4)
            }
            .padding(.top, 12)
        }
        .padding(.horizontal, Theme.gutter)
        .background(alignment: .top) {
            if backdrops {
                NavigationLink(value: shown.route) { picture }.buttonStyle(.plain).contextMenu { menu }
                    .accessibilityLabel(name).accessibilityHint(tr("Opens its page"))
            }
        }
    }

    /// The same as holding its card in the row it stands for.
    private var menu: some View { ItemActions(item: shown, inWatching: shown.isResumable) }

    private var picture: some View {
        Group {
            // Beside a wide picture's words the shade is measured. A phone on its side had only the fade: a dark name on dark art.
            if tablet || low {
                let text = tablet ? CGRect(x: 0.02, y: 0.3, width: 0.55, height: 0.5) : CGRect(x: 0.02, y: 0.38, width: 0.6, height: 0.35)
                PageBackdrop(url: backdropURL(shown), shade: PageShade(bottom: DesignTokens.titleShade, text: text))
            } else {
                ArtworkImage(url: backdropURL(shown), placeholderSymbol: "")
                    .overlay(LinearGradient(stops: [.init(color: .clear, location: 0.35), .init(color: Theme.background.opacity(0.8), location: 0.78), .init(color: Theme.background, location: 1)], startPoint: .top, endPoint: .bottom))
                    .overlay(alignment: .top) {
                        LinearGradient(colors: [Theme.background.opacity(DesignTokens.touchTopShade), .clear], startPoint: .top, endPoint: .bottom).frame(height: DesignTokens.touchTopShadeHeight)
                    }
            }
        }
        .frame(maxWidth: .infinity).frame(height: foot + (tablet ? 190 : 108))
        .contentShape(Rectangle())
        .ignoresSafeArea(edges: .horizontal)
    }
    #endif

    private func backdropURL(_ item: MediaItem) -> URL? { Self.picture(item, app: app) }
    static func picture(_ item: MediaItem, app: AppModel) -> URL? {
        guard let account = app.account, let client = app.client else { return nil }
        return client.artworkURL(account: account, item: item, kind: .backdrop, width: platformValue(tv: 1920, touch: 1280))
    }
}

/// The viewer's libraries as wide tiles.
struct LibraryShelf: View {
    @EnvironmentObject private var app: AppModel
    let libraries: [MediaItem]
    var openLibraries: () -> Void = {}
    var initialFocus = false
    var onFocus: () -> Void = {}
    #if os(tvOS)
    @FocusState private var focusedID: String?
    #endif
    var body: some View {
        VStack(alignment: .leading, spacing: Theme.headingSpacing) {
            // For translators: a tab at the foot of the phone's screen: the film, show and music libraries. As short as you can.
            Button(action: openLibraries) { Label(tr("Libraries"), systemImage: "chevron.forward") }
                .accessibilityLabel(tr("Open Libraries")).padding(.horizontal, Theme.gutter)
            ScrollView(.horizontal, showsIndicators: false) {
                HStack(spacing: Theme.cardSpacing) {
                    // Apple TV reaches Live TV from Home, first in the row like the Libraries card on touch.
                    #if os(tvOS)
                    if app.liveTVOffered { LiveTVTile().focused($focusedID, equals: "live") }
                    #endif
                    ForEach(libraries.filter { !$0.isLiveTvLibrary }) { library in
                        LibraryTile(library: library)
                            #if os(tvOS)
                            .focused($focusedID, equals: library.id)
                            #endif
                    }
                }
                .padding(.horizontal, Theme.gutter)
                #if os(tvOS)
                .padding(.vertical, 24)
                #endif
            }
            .scrollClipDisabled()
            #if os(tvOS)
            .focusSection()
            .task(id: initialFocus) { if initialFocus { focusedID = app.liveTVOffered ? "live" : libraries.first(where: { !$0.isLiveTvLibrary })?.id } }
            .onChange(of: focusedID) { _, id in if id != nil { onFocus() } }
            #endif
        }
    }
}

struct LibraryTile: View {
    @State private var hasArt = false
    /// CAT-20: pictures of the library's newest titles, read as this viewer; empty keeps the icon.
    @State private var pictures: [HeroImage] = []
    @EnvironmentObject private var app: AppModel
    let library: MediaItem
    /// Fixed width in a shelf; nil fills the grid column.
    var width: CGFloat? = platformValue(tv: 420, touch: 220)

    var body: some View {
        #if os(tvOS)
        NavigationLink(value: library.isLiveTvLibrary ? Route.liveTV : (library.musicRoute.map(Route.music) ?? Route.library(library))) { tile }.buttonStyle(.lookCard)
        #else
        NavigationLink(value: library.isLiveTvLibrary ? Route.liveTV : (library.musicRoute.map(Route.music) ?? Route.library(library))) { tile.clipShape(RoundedRectangle(cornerRadius: Theme.corner, style: .continuous)) }.buttonStyle(.plain)
        #endif
    }

    private var tile: some View {
        tileBase
            // One icon until a picture fades in over it: across the tile on a TV, in the corner like Downloads' beside a
            // name that would run into it on a phone.
            .background(Theme.surface)
            .overlay(alignment: platformValue(tv: .center, touch: .topTrailing)) {
                if !hasArt {
                    Image(systemName: library.symbol).font(platformValue(tv: .system(size: 64, weight: .light), touch: .title2)).foregroundStyle(Theme.muted)
                        .padding(platformValue(tv: 0, touch: 14))
                }
            }
            .overlay {
                HStack(spacing: 0) {
                    ForEach(pictures, id: \.tag) { picture in
                        // The empty fallback leaves the tile's own icon showing: two covers each drew their own while loading.
                        ArtworkImage(url: url(picture), fallbackText: "", loaded: picture == pictures.first ? $hasArt : nil)
                    }
                }
            }
            .task(id: (app.account?.key ?? "") + "\u{0}" + library.id) { await loadPictures() }
            // The dark scrim keeps a white name readable over a picture; on the plain placeholder it only muddied
            // the tile (grey into black under the light theme), so the name then uses the text colour instead.
            // Dark enough behind the whole name that white stays readable (4.5:1) over a white picture.
            .overlay {
                if hasArt {
                    LinearGradient(stops: [.init(color: .clear, location: 0.3), .init(color: .black.opacity(0.55), location: 0.72), .init(color: .black.opacity(0.8), location: 1)],
                                   startPoint: .top, endPoint: .bottom)
                }
            }
            .overlay(alignment: .bottomLeading) {
                Text(library.name).look(.button).foregroundStyle(hasArt ? Color.white : Color.primary).padding(platformValue(tv: 20, touch: 12))
            }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(library.name)
            .accessibilityAddTraits(.isButton)
    }

    private func url(_ picture: HeroImage) -> URL? {
        app.account.flatMap {
            app.client?.image(account: $0, id: picture.itemId, type: picture.type == "Backdrop" ? "Backdrop/0" : picture.type,
                              tag: picture.tag, width: Int((width ?? platformValue(tv: 560, touch: 400)) * 2))
        }
    }

    private func loadPictures() async {
        guard let account = app.account, let client = app.client else { pictures = []; hasArt = false; return }
        if let kept = app.libraryPictures[account.key]?[library.id] { pictures = kept; return }
        pictures = []
        hasArt = false
        guard let read = try? await client.libraryArt(account: account, library: library), !Task.isCancelled, app.account == account else { return }
        app.libraryPictures[account.key, default: [:]][library.id] = read
        pictures = read
    }

    /// Fixed 16:9 size in a shelf; in a grid, the column width at 16:9.
    @ViewBuilder private var tileBase: some View {
        if let width {
            Color.clear.frame(width: width, height: width * 9 / 16)
        } else {
            Color.clear.aspectRatio(16 / 9, contentMode: .fit).frame(maxWidth: .infinity)
        }
    }
}

/// Account switcher in the iPhone/iPad toolbar.
struct AccountMenu: View {
    @EnvironmentObject private var app: AppModel
    @State private var signOutAccount: Account?
    var body: some View {
        Menu {
            ForEach(app.accounts, id: \.key) { account in
                let name = [account.username, account.server.displayName(among: app.servers)].compactMap { $0 }.joined(separator: " · ")
                Button { app.select(account) } label: {
                    if account.key == app.account?.key { Label(name, systemImage: "checkmark") }
                    else if !account.isSignedIn { Text(account.username + " · " + tr("Signed out · Sign in again")) }
                    else { Text(name) }
                }
            }
            Divider()
            Button { app.addingAccount = true } label: { Label(tr("Add account"), systemImage: "person.badge.plus") }
            if let current = app.account {
                Button(role: .destructive) { signOutAccount = current } label: { Label(tr("Sign out of {user}", ["user": current.username]), systemImage: "rectangle.portrait.and.arrow.right") }
            }
        } label: {
            Image(systemName: "person.crop.circle").look(.rowHeading)
                .accessibilityLabel(tr("Accounts"))
        }
        .confirmSignOut(account: $signOutAccount)
    }
}
