// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension JellyfinClient {
    /// A film or show library's own Recommended page (BROWSE-08, HOME-15), in the shared order: Continue watching, Next up,
    /// Because you watched, Continue this series, Recently added, Unwatched in a genre, Cast you watch, Recently released,
    /// Top rated. Every row loads by itself; the stream gives the page again each time more of it is ready from the top
    /// down, so a slow row never holds back the ones above it and nothing is pushed down later. A row that can't be read
    /// is left out.
    public func libraryRows(account: Account, library: MediaItem) -> AsyncStream<[HomeRow]> {
        AsyncStream { stream in
            let work = Task {
                let slots = librarySlots(account: account, library: library)
                await withTaskGroup(of: (Int, [HomeRow]).self) { group in
                    for (index, slot) in slots.enumerated() { group.addTask { (index, await slot()) } }
                    var done: [Int: [HomeRow]] = [:], shown = 0
                    for await (index, rows) in group {
                        done[index] = rows.filter { !$0.items.isEmpty }
                        let before = shown
                        while done[shown] != nil { shown += 1 }
                        guard shown > before, !Task.isCancelled else { continue }
                        let page = (0..<shown).flatMap { done[$0] ?? [] }
                        if !page.isEmpty || shown == slots.count { stream.yield(page) }
                    }
                }
                stream.finish()
            }
            stream.onTermination = { _ in work.cancel() }
        }
    }

    private func librarySlots(account: Account, library: MediaItem) -> [@Sendable () async -> [HomeRow]] {
        let shows = library.collectionType == "tvshows"
        let kind = shows ? "Series" : "Movie", watchedKind = shows ? "Episode" : "Movie"

        @Sendable func read(_ path: String, _ parameters: [String: String], fields: String? = nil) async -> [MediaItem] {
            guard !Task.isCancelled else { return [] }
            let query = parameters.merging(["parentId": library.id]) { own, _ in own }.map { URLQueryItem(name: $0.key, value: $0.value) }
            return (try? await page(account: account, path: path, query: query, fieldList: fields).items) ?? []
        }
        @Sendable func titles(_ sort: String) async -> [MediaItem] {
            await read("Items", ["recursive": "true", "includeItemTypes": kind, "sortBy": sort, "sortOrder": "Descending", "limit": "20"])
        }
        @Sendable func history(_ kind: String, filter: String = "IsPlayed", sort: String = "DatePlayed", limit: Int) async -> [MediaItem] {
            await read("Items", ["recursive": "true", "includeItemTypes": kind, "filters": filter, "sortBy": sort,
                                 "sortOrder": "Descending", "limit": String(limit)], fields: "Overview,Genres,People,PrimaryImageAspectRatio,ChildCount")
        }
        // Several rows start from the same reads; each is asked for once.
        let resume = Task { await read("UserItems/Resume", ["mediaTypes": "Video", "limit": "20"],
                                       fields: "Overview,Genres,PrimaryImageAspectRatio,ChildCount,RecursiveItemCount,Trickplay") }
        let played = Task { await history(watchedKind, limit: 40) }
        let liked = Task { await history(kind, filter: "IsFavorite", sort: "DateCreated", limit: 6) }
        let next = Task { shows ? await read("Shows/NextUp", ["limit": "20"]) : [] }
        // What the viewer's genres and cast are counted from: a show stands in for its episodes, which carry neither.
        let watched = Task { () -> [MediaItem] in
            let own = await played.value + resume.value + next.value + liked.value
            guard shows else { return own }
            var seen = Set<String>()
            let ids = own.compactMap { $0.type == "Series" ? $0.id : $0.seriesId }.filter { !$0.isEmpty && seen.insert($0).inserted }.prefix(30)
            guard !ids.isEmpty else { return [] }
            let found = await read("Items", ["recursive": "true", "ids": ids.joined(separator: ",")], fields: "Genres,People")
            let byID = Dictionary(found.map { ($0.id, $0) }) { first, _ in first }
            return ids.compactMap { byID[$0] }
        }

        @Sendable func because() async -> [HomeRow] {
            if !shows, let data = try? await request(account: account, path: "Movies/Recommendations",
                    query: ["parentId": library.id, "categoryLimit": "4", "itemLimit": "12"].map { URLQueryItem(name: $0.key, value: $0.value) }),
               let groups = try? JSONDecoder().decode([MovieRecommendation].self, from: data) {
                let rows = Catalog.movieRecommendationRows(groups)
                if !rows.isEmpty { return rows }
            }
            // The server names nothing until a film is finished; one that is started or a favorite is as good a start.
            let seeds = Catalog.recommendationSeeds(resume: await resume.value, played: await played.value, liked: await liked.value,
                                                    next: await next.value, shows: shows)
            var taken = Set<String>(), rows: [HomeRow] = []
            for (index, seed) in seeds.enumerated() {
                let close = (try? await similar(account: account, itemID: seed.item.id))?
                    // The same title in another library is no tip. A show known by its episode has no year to compare.
                    .filter { $0.type == kind && !taken.contains($0.id) && $0.name.lowercased() != seed.item.name.lowercased() } ?? []
                let picks = Discovery.moreLikeThis(of: seed.item, similar: close)
                taken.formUnion(picks.map(\.id))
                rows.append(HomeRow(id: "rec:because:\(index)", title: Catalog.movieRecommendationTitle(type: seed.liked ? "SimilarToLikedItem" : "", baseline: seed.item.name), items: picks))
            }
            return rows
        }

        var slots: [@Sendable () async -> [HomeRow]] = [
            { [HomeRow(id: "rec:resume", title: tr("Continue watching"), items: await resume.value, wide: true)] }
        ]
        if shows { slots.append { [HomeRow(id: "rec:nextup", title: tr("Next up"), items: Catalog.nextUpBesideResume(resume: await resume.value, next: await next.value), wide: true)] } }
        slots.append { await because() }
        if shows {
            slots.append {
                // Next up without its usual cut-off by date finds the shows someone started and left.
                let left = await read("Shows/NextUp", ["nextUpDateCutoff": "1970-01-01T00:00:00Z", "enableResumable": "false", "limit": "30"])
                let ids = Catalog.continueSeriesIDs(nextUp: left, played: await played.value, resume: await resume.value)
                guard !ids.isEmpty else { return [] }
                let found = await read("Items", ["recursive": "true", "ids": ids.joined(separator: ",")])
                let byID = Dictionary(found.map { ($0.id, $0) }) { first, _ in first }
                let active = Set(await resume.value.compactMap(\.seriesId))
                return [HomeRow(id: "rec:continue-series", title: tr("Continue this series"),
                                items: Catalog.continueSeriesItems(ids.compactMap { byID[$0] }, active: active))]
            }
        }
        slots += [
            { [HomeRow(id: "rec:added", title: tr("Recently added"), items: await titles("DateCreated"))] },
            {
                let own = await watched.value
                // What is already in Continue watching doesn't come back as a tip.
                var seen = Set(await resume.value.flatMap { [$0.id, $0.seriesId].compactMap { $0 } }), rows: [HomeRow] = []
                for (index, genre) in Catalog.topGenresFromHistory(own).enumerated() {
                    let found = await read("Items", ["recursive": "true", "includeItemTypes": kind, "genres": genre, "filters": "IsUnplayed",
                                                     "sortBy": "CommunityRating,DateCreated", "sortOrder": "Descending", "limit": "20"])
                    let picks = Catalog.unwatchedGenrePicks(found, excluding: seen)
                    seen.formUnion(picks.map(\.id))
                    rows.append(HomeRow(id: "rec:genre:\(index)", title: tr("Unwatched in {genre}", ["genre": genre]), items: picks))
                }
                return rows
            },
            {
                let people = Catalog.topCastFromHistory(await watched.value)
                // For translators: a heading over pictures of the actors in what this viewer watches.
                return [HomeRow(id: "rec:people", title: tr("Cast you watch"), items: people.map(\.person),
                                captions: Dictionary(people.map { ($0.person.id, $0.caption) }) { first, _ in first })]
            },
            { [HomeRow(id: "rec:released", title: tr("Recently released"), items: await titles("PremiereDate"))] },
            { [HomeRow(id: "rec:rated", title: tr("Top rated"), items: await titles("CommunityRating"))] }
        ]
        return slots
    }
}

extension Catalog {
    /// What "Because you watched" starts from when the server offers nothing: at most two different titles. Films: started,
    /// then finished, then favorites. Shows: watched, started, favorites, then what is next up.
    public static func recommendationSeeds(resume: [MediaItem], played: [MediaItem], liked: [MediaItem], next: [MediaItem] = [],
                                           shows: Bool, limit: Int = 2) -> [(item: MediaItem, liked: Bool)] {
        func show(_ episode: MediaItem) -> MediaItem? {
            guard episode.type == "Episode", let id = episode.seriesId, !id.isEmpty, let name = episode.seriesName, !name.isEmpty else { return nil }
            return MediaItem(id: id, name: name, type: "Series")
        }
        let own: [(MediaItem, Bool)] = shows
            ? (played + resume).compactMap(show).map { ($0, false) } + liked.map { ($0, true) } + next.compactMap(show).map { ($0, false) }
            : (resume.filter { $0.type == "Movie" } + played).map { ($0, false) } + liked.map { ($0, true) }
        var seen = Set<String>()
        return own.filter { seen.insert($0.0.id).inserted }.prefix(max(0, limit)).map { (item: $0.0, liked: $0.1) }
    }
}
