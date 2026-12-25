// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

/// What Home shows and in which order: every row with its switch, rows to add, and the page the app opens on.
struct HomeEditor: View {
    @EnvironmentObject private var app: AppModel
    @State private var rows: [HomeRow] = []
    @State private var ready = false
    @State private var resetting = false
    @State private var loadError: String?
    /// The order while a row is on its way to a new place.
    @State private var draft: [String]?
    /// Names of rows added here; Home hasn't read them yet.
    @State private var added: [String: String] = [:]
    @State private var choosing: PinKind?
    #if os(tvOS)
    @State private var carried: String?
    @FocusState private var spot: Spot?
    private enum Spot: Hashable { case row(String), move(String), remove(String), carry }
    #endif

    private var libraries: [MediaItem] { rows.first { $0.library }?.items ?? [] }
    private var labels: [String: String] {
        var result = ["watching": tr("Continue watching"), "resume": tr("Continue watching"), "nextup": tr("Next up"), "libraries": tr("Libraries")]
        for (key, title) in HomePreferences.optionalHomeRows { result[key] = title }
        for library in libraries where ["movies", "tvshows"].contains(library.collectionType) {
            result["latest:" + library.id] = tr("Latest in {library}", ["library": library.name])
        }
        for row in rows where !row.items.isEmpty { result[row.id] = row.title }
        for pin in app.homeLayout.pins where result[pin.key] == nil { result[pin.key] = added[pin.key] ?? PinKind(rawValue: pin.kind)?.name ?? tr("Added row") }
        return result
    }
    private var keys: [String] {
        let latest = libraries.filter { ["movies", "tvshows"].contains($0.collectionType) }.map { "latest:" + $0.id }
        let all = ["watching", "resume", "nextup"] + latest + ["libraries"] + app.homeLayout.pins.map(\.key)
        let extra = HomePreferences.optionalHomeRows.map(\.0) + rows.filter { $0.id.hasPrefix("music:") }.map(\.id)
        var layout = app.homeLayout
        if let draft { layout.order = draft }
        return Catalog.editableHomeKeys(keys: all + extra, preferences: layout)
    }
    private var upcomingShows: [MediaItem] {
        var seen = Set<String>()
        return (rows.first { $0.id == "nextup" }?.items ?? []).filter { episode in
            episode.seriesId.map { !$0.isEmpty && seen.insert($0).inserted } ?? false
        }
    }

    var body: some View {
        page
            .onAppear { app.editingHome = true }
            .onDisappear { app.editingHome = false }
            .task { await load() }
            .alert(tr("Restore default layout?"), isPresented: $resetting) {
                Button(tr("Restore"), role: .destructive) { restore() }
                Button(tr("Cancel"), role: .cancel) {}
            } message: {
                Text(tr("Restore your Home rows and the page the app opens on. Library display choices stay as they are."))
            }
    }

    #if os(iOS)
    private var page: some View {
        // For translators: a button: choose which rows the Home page has, and their order.
        SettingsPage(title: tr("Edit Home")) { content }
            // Every row shows its handle: moving rows is what this page is for.
            .environment(\.editMode, .constant(.active))
            .navigationBarTitleDisplayMode(.inline)
            .overlay { if !ready, loadError == nil { ProgressView() } }
            .sheet(item: $choosing) { kind in
                NavigationStack {
                    HomePinPicker(kind: kind) { choose($0, name: $1) }
                        .toolbar { ToolbarItem(placement: .cancellationAction) { Button(tr("Cancel")) { choosing = nil } } }
                }
                .environment(\.playingBarsHeight, 0)
                .environment(\.settingsPane, false)
            }
    }
    #else
    private var page: some View {
        ScrollViewReader { reader in
            // For translators: a button: choose which rows the Home page has, and their order.
            SettingsPage(title: tr("Edit Home")) { content }
                .scrollDisabled(carried != nil)
                .onChange(of: draft) {
                    if let carried { withAnimation(LookSettings.motion(.easeOut(duration: 0.15))) { reader.scrollTo(carried, anchor: .center) } }
                }
        }
        .frame(maxWidth: 1120)
        .padding(.top, 40)
        .overlay { if !ready, loadError == nil { ProgressView() } }
        .overlay(alignment: .bottom) {
            // While a row is carried the remote belongs to it: OK puts it down, Back puts it where it was.
            if let carried {
                Button { putDown() } label: { Color.clear.frame(height: 4) }.buttonStyle(TVPlainStyle()).focused($spot, equals: .carry)
                    .onMoveCommand { direction in
                        switch direction {
                        case .up: move(carried, by: -1)
                        case .down: move(carried, by: 1)
                        default: break
                        }
                    }
                    .onExitCommand { draft = nil; release() }
                    .onAppear { spot = .carry }
                    .accessibilityLabel(labels[carried].map { tr("Move {name}", ["name": $0]) } ?? tr("Move row"))
                    .accessibilityHint(tr("Moving. Up and Down carry it, OK puts it down."))
            }
        }
        .fullScreenCover(item: $choosing) { kind in
            TVPanel(kind.title) { HomePinPicker(kind: kind) { choose($0, name: $1) } }
        }
    }
    #endif

    @ViewBuilder private var content: some View {
        if !ready {
            if let loadError {
                SettingsBlock {
                    SettingsNote(sentences([tr("Couldn't load your Home."), loadError]), warning: true)
                    SettingsButton(tr("Try again")) { Task { await load() } }
                }
            }
        } else {
            if let error = app.homeLayoutError {
                SettingsBlock {
                    SettingsNote(sentences([tr("Couldn't save your Home."), error]), warning: true)
                    SettingsButton(tr("Try again")) { Task { await app.retryHomeLayout() } }
                }
            }
            SettingsBlock(tr("Rows")) {
                #if os(iOS)
                ForEach(keys, id: \.self) { key in
                    SettingsToggle(labels[key] ?? key, isOn: shown(key)).deleteDisabled(pin(key) == nil)
                }
                .onMove { from, to in
                    guard let from = from.first else { return }
                    move(keys[from], by: (to > from ? to - 1 : to) - from)
                    save()
                }
                .onDelete { places in
                    let gone = places.map { keys[$0] }
                    for key in gone { remove(key) }
                }
                #else
                ForEach(keys, id: \.self) { key in televisionRow(key).id(key) }
                #endif
            }
            SettingsBlock(tr("Add a row")) {
                ForEach(PinKind.allCases.filter { $0 != .favorites || !app.homeLayout.pins.contains(HomePin(kind: $0.rawValue)) }) { kind in
                    SettingsButton(kind.addTitle, opens: kind != .favorites) {
                        if kind == .favorites { choose(HomePin(kind: kind.rawValue), name: kind.name) } else { choosing = kind }
                    }
                }
            }
            if !upcomingShows.isEmpty || !app.homeLayout.hiddenSeries.isEmpty {
                SettingsBlock(tr("Shows in Next up")) {
                    ForEach(upcomingShows) { episode in
                        if let id = episode.seriesId {
                            SettingsToggle(episode.seriesName ?? episode.displayEpisodeTitle, isOn: Binding(get: {
                                !app.homeLayout.hiddenSeries.contains(id)
                            }, set: { show in
                                edit { layout in
                                    layout.hiddenSeries.removeAll { $0 == id }
                                    if !show { layout.hiddenSeries.append(id) }
                                }
                            }))
                        }
                    }
                    if Catalog.offersRestoreAllSeries(hidden: app.homeLayout.hiddenSeries, available: upcomingShows.compactMap(\.seriesId)) {
                        SettingsButton(tr("Restore all removed series")) { edit { $0.hiddenSeries = [] } }
                    }
                }
            }
            SettingsBlock(tr("Display")) {
                SettingsToggle(tr("Separate Next up row"), isOn: Binding(get: { !app.homeLayout.mergeWatching }, set: { on in edit { $0.mergeWatching = !on } }))
                SettingsChoice(tr("Open the app on"), selection: Binding(get: { app.homeLayout.landing }, set: { page in edit { $0.landing = page } }),
                               options: [("home", tr("Home")), ("libraries", tr("Libraries"))] + libraries.map { ("library:" + $0.id, $0.name) })
            }
            SettingsBlock { SettingsButton(tr("Restore default layout"), role: .destructive) { resetting = true } }
        }
    }

    #if os(tvOS)
    @ViewBuilder private func televisionRow(_ key: String) -> some View {
        let title = labels[key] ?? key
        HStack(spacing: 8) {
            if carried == key {
                HStack {
                    Text(title).look(.body)
                    Spacer()
                    Image(systemName: "arrow.up.arrow.down").look(.body)
                }
                .foregroundStyle(Theme.onFocused)
                .padding(.horizontal, TVRow.inset).frame(maxWidth: .infinity, minHeight: DesignTokens.settingsRow)
                .background(RoundedRectangle(cornerRadius: TVRow.corner, style: .continuous).fill(Theme.focused))
            } else {
                SettingsToggle(title, isOn: shown(key)).focused($spot, equals: .row(key))
                small(tr("Move {name}", ["name": title]), "arrow.up.arrow.down", .move(key)) { draft = app.homeLayout.order; carried = key }
                if pin(key) != nil {
                    small(tr("Remove {name}", ["name": title]), "xmark", .remove(key)) {
                        let all = keys, next = all.firstIndex(of: key).map { all[$0 == 0 ? min(1, all.count - 1) : $0 - 1] }
                        remove(key)
                        spot = next.map(Spot.row)
                    }
                } else if !app.homeLayout.pins.isEmpty { Color.clear.frame(width: 60, height: 60) }
            }
        }
        .disabled(carried != nil)
        .focusSection()
    }

    private func small(_ label: String, _ symbol: String, _ place: Spot, action: @escaping () -> Void) -> some View {
        Button(action: action) { Label(label, systemImage: symbol) }.buttonStyle(TVBesideRowStyle()).focused($spot, equals: place)
    }

    private func putDown() { save(); release() }

    private func release() {
        let key = carried
        carried = nil
        // The row's own buttons stand again only after this update.
        Task { @MainActor in spot = key.map(Spot.move) }
    }
    #endif

    private func shown(_ key: String) -> Binding<Bool> {
        Binding(get: { app.homeLayout.isHomeRowVisible(key) }, set: { on in
            edit { if $0.isHomeRowVisible(key) != on { $0.toggleHomeRowVisibility(key) } }
        })
    }

    private func pin(_ key: String) -> HomePin? { app.homeLayout.pins.first { $0.key == key } }

    private func edit(_ change: @escaping (inout HomePreferences) -> Void) { Task { await app.editHomeLayout(change) } }

    private func move(_ key: String, by delta: Int) {
        draft = Catalog.moveHomeRow(order: draft ?? app.homeLayout.order, visible: keys, key: key, delta: delta)
    }

    /// The draft stands until the layout has it, so the row doesn't jump back in between.
    private func save() {
        guard let order = draft else { return }
        Task {
            await app.editHomeLayout { $0.order = order }
            if draft == order { draft = nil }
        }
    }

    private func remove(_ key: String) {
        edit { layout in
            layout.pins.removeAll { $0.key == key }; layout.order.removeAll { $0 == key }; layout.hidden.removeAll { $0 == key }
        }
    }

    private func choose(_ pin: HomePin, name: String) {
        added[pin.key] = name
        choosing = nil
        edit { if !$0.pins.contains(pin) { $0.pins.append(pin) } }
    }

    private func restore() {
        edit {
            // How each library is drawn stays, and what was taken out of Continue watching doesn't come back (HOME-32).
            var fresh = HomePreferences()
            fresh.libraries = $0.libraries
            fresh.putAway = $0.putAway
            $0 = fresh
        }
    }

    private func load() async {
        guard let account = app.account, let client = app.client else { return }
        loadError = nil
        if app.homeLayoutPending.contains(account.key) { await app.retryHomeLayout() }
        else { await app.loadHomeLayout(account: account, client: client) }
        do {
            guard !Task.isCancelled, app.account == account else { return }
            let home = try await client.homeContent(account: account, preferences: app.homeLayouts[account.key] ?? .init(),
                                                    catalogRevision: app.catalogRevision)
            guard !Task.isCancelled, app.account == account else { return }
            rows = home.rows
            ready = app.homeLayouts[account.key] != nil || app.homeLayoutError == nil
            loadError = ready ? nil : app.homeLayoutError
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch { if !Task.isCancelled { loadError = error.localizedDescription } }
    }
}

/// The kinds of row a viewer can add, named as the saved layout names them.
private enum PinKind: String, CaseIterable, Identifiable {
    case collection = "COLLECTION", playlist = "PLAYLIST", favorites = "FAVORITES", genre = "GENRE", studio = "STUDIO"
    var id: String { rawValue }
    var name: String {
        switch self {
        case .collection: tr("Collection")
        case .playlist: tr("Playlist")
        case .favorites: tr("Favorites")
        case .genre: tr("Genre")
        case .studio: tr("Studio")
        }
    }
    var addTitle: String {
        switch self {
        case .collection: tr("Add a collection")
        case .playlist: tr("Add a playlist")
        case .favorites: tr("Add favorites")
        case .genre: tr("Add a genre")
        case .studio: tr("Add a studio")
        }
    }
    var title: String {
        switch self {
        case .collection: tr("Choose a collection")
        case .playlist: tr("Choose a playlist")
        case .favorites: tr("Favorites")
        case .genre: tr("Choose a genre")
        case .studio: tr("Choose a studio")
        }
    }
}

/// One collection, playlist, genre or studio out of all the server has; more are read as the list nears its end.
private struct HomePinPicker: View {
    @EnvironmentObject private var app: AppModel
    let kind: PinKind
    let choose: (HomePin, String) -> Void
    @State private var request = Request()
    @State private var term = ""
    @State private var items: [MediaItem] = []
    @State private var total: Int?
    @State private var problem: String?

    private struct Request: Equatable {
        var term = ""
        var start = 0
        var attempt = 0
    }

    var body: some View {
        Group {
            #if os(iOS)
            SettingsPage(title: kind.title) { SettingsBlock { found } }
                .navigationBarTitleDisplayMode(.inline)
                .searchable(text: $term, placement: .navigationBarDrawer(displayMode: .always), prompt: tr("Find by name"))
            #else
            TextField(tr("Find by name"), text: $term)
            LazyVStack(alignment: .leading, spacing: 4) { found }
            #endif
        }
        .onChange(of: term) {
            items = []; total = nil; problem = nil
            request = Request(term: String(term.trimmingCharacters(in: .whitespaces).prefix(200)))
        }
        .task(id: request) { await read() }
    }

    @ViewBuilder private var found: some View {
        ForEach(items) { item in
            let pin = HomePin(kind: kind.rawValue, value: [.genre, .studio].contains(kind) ? item.name : item.id)
            let there = app.homeLayout.pins.contains(pin)
            SettingsButton(item.name, value: there ? tr("On Home") : nil) { choose(pin, item.name) }
                .disabled(there)
                .onAppear { if item.id == items.last?.id, let total, items.count < total { request.start = items.count } }
        }
        if let problem {
            SettingsNote(sentences([tr("Couldn't read the list."), problem]), warning: true)
            SettingsButton(tr("Try again")) { self.problem = nil; request.attempt += 1 }
        } else if total == nil {
            SettingsNote(tr("Loading…"))
        } else if items.isEmpty {
            SettingsNote(request.term.isEmpty ? tr("Nothing here yet.") : tr("Nothing found for “{query}”.", ["query": request.term]))
        }
    }

    private func read() async {
        guard let account = app.account, let client = app.client else { return }
        let asked = request
        do {
            if !asked.term.isEmpty, asked.start == 0 { try await Task.sleep(for: .milliseconds(300)) }
            let page = try await client.homePinChoices(account: account, kind: kind.rawValue, term: asked.term, start: asked.start)
            try Task.checkCancellation()
            guard app.account == account, request == asked else { return }
            let known = Set(items.map(\.id))
            items += page.items.filter { !known.contains($0.id) }
            // A page without anything new ends the list, whatever the server counted.
            total = page.items.contains { !known.contains($0.id) } ? page.totalRecordCount : items.count
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch { if !Task.isCancelled, request == asked { problem = error.localizedDescription } }
    }
}
