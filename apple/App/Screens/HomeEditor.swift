// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import SwiftUI

struct HomeEditor: View {
    @EnvironmentObject private var app: AppModel
    @State private var rows: [HomeRow] = []
    @State private var ready = false
    @State private var reset = false
    @State private var loadError: String?

    private var libraries: [MediaItem] { rows.first { $0.library }?.items ?? [] }
    private var labels: [String: String] {
        var result = ["watching": "Continue watching", "resume": "Continue watching", "nextup": "Next up", "libraries": "Libraries"]
        for (key, title) in HomePreferences.optionalHomeRows { result[key] = title }
        for library in libraries where ["movies","tvshows"].contains(library.collectionType) {
            result["latest:" + library.id] = "Latest in " + library.name
        }
        for row in rows where !row.items.isEmpty { result[row.id] = row.title }
        for pin in app.homeLayout.pins where result[pin.key] == nil { result[pin.key] = "Pinned " + pin.kind.lowercased() }
        return result
    }
    private var keys: [String] {
        let latest = libraries.filter { ["movies","tvshows"].contains($0.collectionType) }.map { "latest:" + $0.id }
        let all = ["watching","resume","nextup"] + latest + ["libraries"] + app.homeLayout.pins.map(\.key)
        let extra = HomePreferences.optionalHomeRows.map(\.0) + rows.filter { $0.id.hasPrefix("music:") }.map(\.id)
        return Catalog.editableHomeKeys(keys: all + extra, preferences: app.homeLayout)
    }
    private var suggestedSeries: [MediaItem] {
        var seen = Set<String>()
        return (rows.first { $0.id == "nextup" }?.items ?? []).filter { episode in
            episode.seriesId.map { !$0.isEmpty && seen.insert($0).inserted } ?? false
        }
    }
    var body: some View {
        Form {
            if !ready {
                if let loadError { Text(loadError); Button("Retry") { Task { await load() } } }
                else { ProgressView() }
            } else {
                Section("Start on") {
                    Picker("Landing screen", selection: Binding(get: { app.homeLayout.landing }, set: { choice in
                        Task { await app.editHomeLayout { $0.landing = choice } }
                    })) {
                        Text("Home").tag("home")
                        Text("Libraries").tag("libraries")
                        ForEach(libraries) { Text($0.name).tag("library:" + $0.id) }
                    }
                }
                Section("Rows") {
                    Toggle("Separate Next up row", isOn: Binding(get: { !app.homeLayout.mergeWatching }, set: { value in
                        Task { await app.setSeparateNextUp(value) }
                    }))
                    ForEach(keys, id: \.self) { key in
                        let title = labels[key] ?? key
                        Menu {
                            Button(!app.homeLayout.isHomeRowVisible(key) ? "Show row" : "Hide row") {
                                Task { await app.editHomeLayout { layout in
                                    layout.toggleHomeRowVisibility(key)
                                } }
                            }
                            Button("Move up") { move(key, by: -1) }.disabled(key == keys.first)
                            Button("Move down") { move(key, by: 1) }.disabled(key == keys.last)
                            if app.homeLayout.pins.contains(where: { $0.key == key }) {
                                Button("Unpin", role: .destructive) { Task { await app.editHomeLayout {
                                    $0.pins.removeAll { $0.key == key }; $0.order.removeAll { $0 == key }; $0.hidden.removeAll { $0 == key }
                                } } }
                            }
                        } label: {
                            HStack { Text(title); Spacer(); if !app.homeLayout.isHomeRowVisible(key) { Text("Hidden").foregroundStyle(.secondary) } }
                        }
                    }
                }
                Section("Next up") {
                    if suggestedSeries.isEmpty && app.homeLayout.hiddenSeries.isEmpty { Text("No series in Next up.") }
                    ForEach(suggestedSeries) { episode in
                        if let id = episode.seriesId {
                            Toggle(episode.seriesName ?? episode.displayEpisodeTitle, isOn: Binding(get: {
                                !app.homeLayout.hiddenSeries.contains(id)
                            }, set: { show in Task { await app.editHomeLayout { layout in
                                layout.hiddenSeries.removeAll { $0 == id }
                                if !show { layout.hiddenSeries.append(id) }
                            } } }))
                        }
                    }
                    if Catalog.offersRestoreAllSeries(hidden: app.homeLayout.hiddenSeries, available: suggestedSeries.compactMap(\.seriesId)) {
                        Button("Restore all removed series") { Task { await app.editHomeLayout { $0.hiddenSeries = [] } } }
                    }
                }
                Section("Pin a row") {
                    Button("Favorites") { add(HomePin(kind: "FAVORITES")) }
                        .disabled(app.homeLayout.pins.contains(HomePin(kind: "FAVORITES")))
                    ForEach([("COLLECTION","Collection"),("PLAYLIST","Playlist"),("GENRE","Genre"),("STUDIO","Studio")], id: \.0) { kind, label in
                        NavigationLink(label) { HomePinPicker(kind: kind, label: label) }
                    }
                }
                if let error = app.homeLayoutError {
                    Section { Text(error); Button("Retry save") { Task { await app.retryHomeLayout() } } }
                }
                Button("Restore Home defaults", role: .destructive) { reset = true }
            }
        }
        .onAppear { app.editingHome = true }
        .onDisappear { app.editingHome = false }
        .navigationTitle("Edit Home")
        .disabled(app.homeLayoutSaving)
        .task { await load() }
        .confirmationDialog("Restore Home defaults?", isPresented: $reset) {
            Button("Restore defaults", role: .destructive) { Task { await app.editHomeLayout {
                // How each library is drawn stays, and what was taken out of Continue watching doesn't come back (HOME-32).
                var fresh = HomePreferences()
                fresh.libraries = $0.libraries
                fresh.putAway = $0.putAway
                $0 = fresh
            } } }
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
            loadError = app.homeLayoutError
        } catch ClientError.invalidCredentials { app.expire(account) }
        catch { if !Task.isCancelled { loadError = error.localizedDescription } }
    }
    private func move(_ key: String, by delta: Int) {
        let visible = keys
        Task { await app.editHomeLayout { $0.order = Catalog.moveHomeRow(order: $0.order, visible: visible, key: key, delta: delta) } }
    }
    private func add(_ pin: HomePin) { Task { await app.editHomeLayout { if !$0.pins.contains(pin) { $0.pins.append(pin) } } } }
}

private struct HomePinPicker: View {
    @EnvironmentObject private var app: AppModel
    let kind: String
    let label: String
    @State private var term = ""
    @State private var start = 0
    @State private var result: ItemPage?
    @State private var loadedKey: String?
    @State private var error: String?
    @State private var retry = 0
    private var key: String { [app.account?.key ?? "", kind, term, String(start), String(retry)].joined(separator: "\u{0}") }
    var body: some View {
        List {
            if loadedKey != key { ProgressView() }
            else if let error { Text(error); Button("Retry") { retry += 1 } }
            else if let result {
                if result.items.isEmpty { Text("No matches") }
                ForEach(result.items) { item in
                    let pin = HomePin(kind: kind, value: ["GENRE","STUDIO"].contains(kind) ? item.name : item.id)
                    Button {
                        Task { await app.editHomeLayout { layout in if !layout.pins.contains(pin) { layout.pins.append(pin) } } }
                    } label: {
                        HStack { Text(item.name); Spacer(); if app.homeLayout.pins.contains(pin) { Image(systemName: "checkmark").accessibilityLabel("Pinned") } }
                    }.disabled(app.homeLayout.pins.contains(pin) || app.homeLayoutSaving)
                }
                if start > 0 { Button("Previous page") { start = max(0, start - 24) } }
                if start + result.items.count < result.totalRecordCount { Button("Next page") { start += 24 } }
            }
        }
        .searchable(text: $term)
        .onChange(of: term) { _, _ in start = 0 }
        .navigationTitle(label)
        .task(id: key) {
            let request = key
            guard let account = app.account, let client = app.client else { return }
            do {
                if !term.isEmpty { try await Task.sleep(for: .milliseconds(200)) }
                let page = try await client.homePinChoices(account: account, kind: kind, term: String(term.prefix(200)), start: start)
                try Task.checkCancellation()
                guard app.account == account, key == request else { return }
                result = page; error = nil; loadedKey = request
            } catch ClientError.invalidCredentials { app.expire(account) }
            catch { if !Task.isCancelled && key == request { self.error = error.localizedDescription; loadedKey = request } }
        }
    }
}
