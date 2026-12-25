// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

actor HomeShowDateCache {
    private struct Viewer: Hashable {
        let server: URL
        let user: String
    }
    private var viewers: [Viewer: (revision: Int, cache: Dates)] = [:]

    func cache(for account: Account, revision: Int, refresh: Bool) -> Dates {
        let viewer = Viewer(server: account.server.url, user: account.userId)
        if !refresh, let saved = viewers[viewer], saved.revision == revision { return saved.cache }
        // An earlier Home load can still be reading. Its answers belong to its own cache.
        let fresh = Dates()
        viewers[viewer] = (revision, fresh)
        return fresh
    }

    actor Dates {
        private var saved: [String: String] = [:]

        func dates(for items: [MediaItem],
                   read: @escaping @Sendable (String) async throws -> String?) async throws -> [String: String] {
            var episodes: [String: [String]] = [:]
            var shows: [String] = []
            var seen = Set<String>()
            for item in items {
                guard !item.isResumable, let series = item.watchingSeries, seen.insert(item.id).inserted else { continue }
                if episodes[series] == nil { shows.append(series) }
                episodes[series, default: []].append(item.id)
            }
            var missing: [(String, [String])] = []
            for series in shows {
                let ids = episodes[series]!
                if let date = ids.lazy.compactMap({ self.saved[$0] }).first {
                    for id in ids { saved[id] = date }
                } else if missing.count < 24 {
                    missing.append((series, ids))
                }
            }
            guard !missing.isEmpty else { return saved }

            // URLRequest's timeout measures inactivity. Bound the whole batch even if a response keeps trickling in.
            try await withThrowingTaskGroup(of: ([String], String?)?.self) { group in
                for (series, ids) in missing {
                    group.addTask { (ids, try await read(series)) }
                }
                group.addTask {
                    try await Task.sleep(for: .milliseconds(1200))
                    return nil
                }
                defer { group.cancelAll() }
                for _ in missing {
                    guard let answer = try await group.next(), let (ids, date) = answer else { break }
                    if let date, !date.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        for id in ids { saved[id] = date }
                    }
                }
            }
            return saved
        }
    }
}

extension JellyfinClient {
    private enum HomeRead: Sendable {
        case resume, next(NextUpRule), libraries, music(MediaItem), latest(MediaItem, UserConfiguration), pin(HomePin)
        var row: HomeRow {
            switch self {
            case .resume: HomeRow(id: "resume", title: tr("Continue watching"), items: [], wide: true)
            case .next: HomeRow(id: "nextup", title: tr("Next up"), items: [], wide: true)
            case .libraries: HomeRow(id: "libraries", title: tr("Libraries"), items: [], library: true)
            case .music(let view): HomeRow(id: "music:" + view.id, title: tr("Recently played music"), items: [])
            case .latest(let view, _): HomeRow(id: "latest:\(view.id)", title: tr("Latest in {library}", ["library": view.name]), items: [])
            case .pin(let pin):
                let label: String
                switch pin.kind {
                case "COLLECTION": label = tr("Pinned collection")
                case "PLAYLIST": label = tr("Pinned playlist")
                case "FAVORITES": label = tr("Pinned favorites")
                case "GENRE": label = tr("Pinned genre")
                case "STUDIO": label = tr("Pinned studio")
                default: label = tr("Pinned")
                }
                return HomeRow(id: pin.key, title: label, items: [])
            }
        }
    }

    private enum HomeAnswer: Sendable {
        case layout(HomePreferences)
        case row(HomeRead, HomeRow, UserConfiguration, ClientError?, showWatched: [String: String] = [:])
    }

    /// Deliver raw, ordered shelves plus the outstanding keys. The UI can apply its saved placement at every update.
    public func homeContent(account: Account, preferences: HomePreferences = .init(),
                            catalogRevision: Int = 0, refresh: Bool = false,
                            loadPreferences: (@MainActor @Sendable () async throws -> HomePreferences)? = nil,
                            progress: (@MainActor @Sendable (HomeContent) async -> Void)? = nil) async throws -> HomeContent {
        let dateCache = await homeShowDates.cache(for: account, revision: catalogRevision, refresh: refresh)
        var layout = preferences
        var layoutReady = false
        var unavailable = Set<String>()
        var confirmed = Set<String>()
        var failures: [ClientError] = []
        var warnings: [String] = []
        var seenPins = Set<String>()
        var ordered: [HomeRead] = [.resume, .next(preferences.nextUp), .libraries]
        var answers: [String: HomeRow] = [:]
        var showWatched: [String: String] = [:]
        func snapshot() -> HomeContent {
            var rows = ordered.map { answers[$0.row.id] ?? $0.row }
            if answers["libraries"] == nil {
                // A saved Latest shelf may precede Resume. Unknown default-order libraries follow watching.
                var seen = Set<String>()
                let saved = layout.order.filter { $0.hasPrefix("latest:") && seen.insert($0).inserted }
                rows.insert(contentsOf: saved.map { HomeRow(id: $0, title: "", items: []) }, at: 2)
            }
            let pending = Set(rows.map(\.id)).subtracting(answers.keys)
            return HomeContent(rows: rows.filter { !$0.items.isEmpty || pending.contains($0.id) || unavailable.contains($0.id) }, warnings: warnings, pending: pending,
                               evidence: .init(showWatched: showWatched), unavailable: unavailable, confirmedLibraries: confirmed.contains("libraries"))
        }
        return try await withThrowingTaskGroup(of: HomeAnswer.self) { group in
            group.addTask {
                let value = try await loadPreferences?() ?? preferences
                return .layout(value)
            }
            var queue = ordered[...]
            var outstanding = 0
            func submit(_ read: HomeRead) {
                outstanding += 1
                group.addTask {
                    do {
                        if case .libraries = read {
                            async let views = self.readHomeRow(read, account: account)
                            async let configuration = self.configuration(account: account)
                            return try await .row(read, views, configuration, nil)
                        }
                        let row = try await self.readHomeRow(read, account: account)
                        if case .next = read {
                            let dates = try await dateCache.dates(for: row.items) { series in
                                try await self.homeEvidenceItems(account: account, query: self.playedEpisodes(series, limit: 1), timeout: 1.2)
                                    .first?.userData.lastPlayedDate
                            }
                            return .row(read, row, .init(), nil, showWatched: dates)
                        }
                        return .row(read, row, .init(), nil)
                    }
                    catch ClientError.invalidCredentials { throw ClientError.invalidCredentials }
                    catch {
                        try Task.checkCancellation()
                        return .row(read, read.row, .init(), error as? ClientError ?? .invalidResponse)
                    }
                }
            }
            for _ in 0..<min(4, queue.count) { submit(queue.removeFirst()) }
            while let answer = try await group.next() {
                try Task.checkCancellation()
                switch answer {
                case .layout(let value):
                    // SET-35: the row follows the rule the server just gave, not the one this device had.
                    if value.nextUp != layout.nextUp { submit(.next(value.nextUp)) }
                    layout = value
                    layoutReady = true
                    let pins = value.pins.filter { seenPins.insert($0.key).inserted }.map(HomeRead.pin)
                    ordered.append(contentsOf: pins)
                    queue.append(contentsOf: pins)
                case .row(let read, let row, let configuration, let failure, let dates):
                    outstanding -= 1
                    if case .next(let rule) = read {
                        // The layout may have changed the rule while this was on its way.
                        guard rule == layout.nextUp else { break }
                        showWatched = dates
                    }
                    answers[row.id] = row
                    if let failure {
                        failures.append(failure)
                        warnings.append("\(row.title): \(failure.localizedDescription)")
                        if failure == .network { unavailable.insert(row.id) }
                    } else {
                        confirmed.insert(row.id)
                    }
                    if case .libraries = read {
                        answers[row.id] = HomeRow(id: row.id, title: row.title, items: configuration.homeLibraries(row.items), library: true)
                        let latest: [HomeRead] = row.items.filter {
                            ["movies", "tvshows"].contains($0.collectionType ?? "") && configuration.allowsLatest($0.id)
                        }.map { .latest($0, configuration) }
                        if let music = row.items.first(where: { $0.collectionType == "music" }) {
                            ordered.append(.music(music))
                            queue.append(.music(music))
                        }
                        ordered.insert(contentsOf: latest, at: 2)
                        queue.append(contentsOf: latest)
                    }
                }
                while outstanding < 4, let read = queue.popFirst() { submit(read) }
                if layoutReady, let progress { await progress(snapshot()) }
            }
            if confirmed.isEmpty, let failure = failures.first(where: { $0 != .network }) ?? failures.first { throw failure }
            return snapshot()
        }
    }

    private func readHomeRow(_ read: HomeRead, account: Account) async throws -> HomeRow {
        let base = read.row
        var title = base.title
        let items: [MediaItem]
        switch read {
        case .resume: items = try await resume(account: account)
        case .next(let rule): items = try await nextUp(account: account, rule: rule)
        case .libraries: items = try await views(account: account)
        case .music(let library):
            let page = try await musicPage(account: account, request: MusicCatalog.landing(.played, library: library.id))
            items = MusicCatalog.recentlyPlayed(page.items.map(\.track)).map {
                var tile = MediaItem(id: $0.id, name: $0.name, type: $0.type)
                if !$0.image.isEmpty { tile.imageTags["Primary"] = $0.image }
                return tile
            }
        case .latest(let library, let config): items = try await config.homeLatest(latest(account: account, parentID: library.id))
        case .pin(let pin):
            let scope = pin.query
            var query = [URLQueryItem(name: "limit", value: String(scope.limit)),
                         URLQueryItem(name: "fields", value: "Overview,Genres,Settings,Trickplay")]
            if !scope.recursive {
                let parent = try await item(account: account, id: scope.parentID)
                guard parent.type == (pin.kind == "COLLECTION" ? "BoxSet" : "Playlist") else { return base }
                title = parent.name
                query.append(URLQueryItem(name: "parentId", value: scope.parentID))
            } else {
                switch pin.kind {
                case "FAVORITES": title = tr("Favorites")
                case "GENRE", "STUDIO": title = pin.value
                default: return base
                }
                query += [URLQueryItem(name: "recursive", value: "true"),
                          URLQueryItem(name: "includeItemTypes", value: scope.itemTypes)]
                query += scope.filters.query()
            }
            items = try JSONDecoder().decode(ItemPage.self, from: await request(account: account, path: "Items", query: query)).items
        }
        return HomeRow(id: base.id, title: title, items: items, library: base.library, wide: base.wide)
    }

    private func homeEvidenceItems(account: Account, query: [URLQueryItem], timeout: TimeInterval) async throws -> [MediaItem] {
        do {
            let data = try await request(server: account.server, path: "Items", query: query + [
                URLQueryItem(name: "userId", value: account.userId), URLQueryItem(name: "enableUserData", value: "true")
            ], token: account.accessToken, identity: account.deviceID, timeout: timeout)
            return try JSONDecoder().decode(ItemPage.self, from: data).items
        } catch ClientError.invalidCredentials { throw ClientError.invalidCredentials }
        catch { try Task.checkCancellation(); return [] }
    }

    private func playedEpisodes(_ series: String, limit: Int) -> [URLQueryItem] {
        [URLQueryItem(name: "parentId", value: series), URLQueryItem(name: "recursive", value: "true"),
         URLQueryItem(name: "includeItemTypes", value: "Episode"), URLQueryItem(name: "sortBy", value: "DatePlayed"),
         URLQueryItem(name: "sortOrder", value: "Descending"), URLQueryItem(name: "limit", value: String(limit)),
         URLQueryItem(name: "fields", value: ""), URLQueryItem(name: "enableImages", value: "false"),
         URLQueryItem(name: "enableTotalRecordCount", value: "false")]
    }

    /// HOME-32: when anything of a show was last watched; blank when nothing was. A failed read throws: without the date a show
    /// can't be put away safely.
    public func showLastWatched(account: Account, seriesID: String) async throws -> String {
        let data = try await request(account: account, path: "Items", query: playedEpisodes(seriesID, limit: 1))
        return try JSONDecoder().decode(ItemPage.self, from: data).items.first?.userData.lastPlayedDate ?? ""
    }

    /// Read optional facts only for actual collisions, after publishing the settled shelves.
    public func watchingEvidence(rows: [HomeRow], account: Account, showWatched: [String: String] = [:]) async throws -> HomeWatchingEvidence {
        let resume = rows.first { $0.id == "resume" }?.items ?? []
        let next = rows.first { $0.id == "nextup" }?.items ?? []
        let names = Dictionary(grouping: (resume + next).filter { $0.watchingSeries != nil }) {
            ($0.seriesName ?? "").trimmingCharacters(in: .whitespacesAndNewlines).lowercased()
        }
        var copies = Set<String>()
        for (name, items) in names where !name.isEmpty {
            let ids = Set(items.compactMap(\.watchingSeries))
            if ids.count > 1 { copies.formUnion(ids) }
        }
        let ids = copies.sorted().prefix(24)
        let series = ids.isEmpty ? [] : try await homeEvidenceItems(account: account, query: [
            URLQueryItem(name: "ids", value: ids.joined(separator: ",")), URLQueryItem(name: "fields", value: "ProviderIds")
        ], timeout: 0.85)
        var result = HomeWatchingEvidence(series: series, showWatched: showWatched)
        let aliases = result.aliases()
        let active = Set(resume.filter { $0.userData.lastPlayedDate != nil }.compactMap(\.watchingSeries).map { aliases[$0] ?? $0 })
        var historyIDs = Set<String>()
        for item in next where !item.isResumable && (item.parentIndexNumber ?? 0) > 0 && (item.indexNumber ?? 0) > 1 {
            guard let id = item.watchingSeries, active.contains(aliases[id] ?? id),
                  !resume.contains(where: { $0.id == item.id }), historyIDs.insert(id).inserted else { continue }
            result.history += try await homeEvidenceItems(account: account, query: playedEpisodes(id, limit: 12), timeout: 0.85)
            if historyIDs.count == 4 { break }
        }
        return result
    }
}

extension JellyfinClient {
    public func homePinChoices(account: Account, kind: String, term: String, start: Int) async throws -> ItemPage {
        let path: String
        var query = [URLQueryItem(name: "limit", value: "24"), URLQueryItem(name: "startIndex", value: String(start)),
                     URLQueryItem(name: "sortBy", value: "SortName"), URLQueryItem(name: "recursive", value: "true")]
        if !term.isEmpty { query.append(URLQueryItem(name: "searchTerm", value: term)) }
        switch kind {
        case "COLLECTION", "PLAYLIST":
            path = "Items"
            query += [URLQueryItem(name: "includeItemTypes", value: kind == "COLLECTION" ? "BoxSet" : "Playlist"),
                      URLQueryItem(name: "fields", value: "Settings,ChildCount")]
        case "GENRE": path = "Genres"; query.append(URLQueryItem(name: "includeItemTypes", value: "Movie,Series"))
        case "STUDIO": path = "Studios"; query.append(URLQueryItem(name: "includeItemTypes", value: "Movie,Series"))
        default: throw ClientError.invalidResponse
        }
        return try JSONDecoder().decode(ItemPage.self, from: await request(account: account, path: path, query: query))
    }
}

extension UserConfiguration {
    private func excluded(_ field: String) -> Set<String> {
        guard case .array(let entries) = fields[field] else { return [] }
        return Set(entries.compactMap(\.string))
    }
    func allowsLatest(_ id: String) -> Bool { !excluded("LatestItemsExcludes").contains(id) }
    func homeLatest(_ items: [MediaItem]) -> [MediaItem] {
        fields["HidePlayedInLatest"] == .bool(true) ? items.filter { !$0.userData.played } : items
    }
    func homeLibraries(_ items: [MediaItem]) -> [MediaItem] {
        let hidden = excluded("MyMediaExcludes")
        return items.filter { !hidden.contains($0.id) }
    }
}

extension JellyfinClient {
    /// Home's optional shelves; each can fail independently. A library's own page is `libraryRows`.
    public func recommendations(account: Account, preferences: HomePreferences? = nil,
                                resume: [MediaItem] = [], next: [MediaItem] = []) async -> [HomeRow] {
        let because = "personal:because-you-watched", genre = "personal:top-genres"
        let series = "personal:continue-series", cast = "personal:people"
        func wants(_ id: String) -> Bool { preferences?.isHomeRowVisible(id) ?? true }
        guard HomePreferences.optionalHomeRows.contains(where: { wants($0.0) }) else { return [] }
        func query(_ parameters: [String: String]) -> [URLQueryItem] {
            parameters.map { URLQueryItem(name: $0.key, value: $0.value) }
        }
        func items(_ parameters: [String: String]) async -> [MediaItem] {
            guard !Task.isCancelled else { return [] }
            return (try? await page(account: account, path: "Items", query: query(parameters),
                                    fieldList: "Overview,Genres,People,UserData,ChildCount").items) ?? []
        }
        let history = await items(["recursive":"true", "includeItemTypes":"Movie,Episode", "filters":"IsPlayed",
                                   "sortBy":"DatePlayed", "sortOrder":"Descending", "limit":"40"])
        var rows: [HomeRow] = []
        if wants(because), let data = try? await request(account: account, path: "Movies/Recommendations",
                query: query(["categoryLimit":"5", "itemLimit":"16"])),
           let groups = try? JSONDecoder().decode([MovieRecommendation].self, from: data) {
            rows = Catalog.movieRecommendationRows(groups, keyPrefix: because, maxRows: preferences == nil ? 2 : 1)
        }
        if wants(because), rows.isEmpty, let seed = (history + resume).first,
           let matches = try? await similar(account: account, itemID: seed.seriesId ?? seed.id) {
            let picks = Catalog.unwatchedGenrePicks(matches, excluding: [seed.seriesId ?? seed.id])
            rows.append(HomeRow(id: because, title: Catalog.movieRecommendationTitle(type: "", baseline: seed.seriesName ?? seed.name), items: picks))
        }
        if wants(series) {
            let ids = Catalog.continueSeriesIDs(nextUp: next, played: history, resume: resume, hidden: Set(preferences?.hiddenSeries ?? []))
            if !ids.isEmpty {
                let found = await items(["recursive":"true", "ids":ids.joined(separator: ","), "includeItemTypes":"Series"])
                rows.append(HomeRow(id: series, title: tr("Continue this series"), items: Catalog.continueSeriesItems(found)))
            }
        }
        if wants(genre), let name = Catalog.topGenresFromHistory(history).first {
            let picks = await items(["recursive":"true", "genres":name, "filters":"IsUnplayed", "limit":"32",
                                     "includeItemTypes":"Movie,Series",
                                     "sortBy":"CommunityRating", "sortOrder":"Descending"])
            rows.append(HomeRow(id: genre, title: tr("Unwatched in {genre}", ["genre": name]),
                                items: Catalog.unwatchedGenrePicks(picks, excluding: Set(rows.flatMap(\.items).map(\.id)))))
        }
        if wants(cast) {
            let people = Catalog.topCastFromHistory(history)
            // For translators: a heading over pictures of the actors in what this viewer watches.
            rows.append(HomeRow(id: cast, title: tr("Cast you watch"), items: people.map(\.person),
                                captions: Dictionary(uniqueKeysWithValues: people.map { ($0.person.id, $0.caption) })))
        }
        return rows.filter { !$0.items.isEmpty }
    }

    /// What Search shows before anything is typed: what's next in the viewer's shows, then titles they haven't seen.
    /// `leavingOut`: the shows the viewer took off Continue watching or hid from Next up.
    public func searchSuggestions(account: Account, leavingOut shows: Set<String> = []) async -> [HomeRow] {
        @Sendable func items(_ path: String, _ parameters: [String: String]) async -> [MediaItem] {
            (try? await page(account: account, path: path, query: parameters.sorted { $0.key < $1.key }.map { URLQueryItem(name: $0.key, value: $0.value) },
                             fieldList: "Overview,UserData,ChildCount").items) ?? []
        }
        async let next = try? await nextUp(account: account)
        async let suggested = items("Items/Suggestions", ["type": "Movie,Series", "limit": "16"])
        async let popular = items("Items", ["recursive": "true", "includeItemTypes": "Movie,Series", "filters": "IsUnplayed",
                                            "sortBy": "CommunityRating,DateCreated", "sortOrder": "Descending", "limit": "16"])
        var seen = Set<String>()
        let upNext = (await next ?? []).filter { !$0.isMissing && !shows.contains($0.seriesId ?? "") && seen.insert($0.id).inserted }.prefix(12)
        return [HomeRow(id: "suggest:nextup", title: tr("Up next"), items: Array(upNext), wide: true),
                HomeRow(id: "suggest:picks", title: tr("Suggested for you"), items: Catalog.searchSuggestions(await suggested, popular: await popular))]
            .filter { !$0.items.isEmpty }
    }
}
