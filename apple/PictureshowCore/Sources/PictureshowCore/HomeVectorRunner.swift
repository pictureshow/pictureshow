// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Deterministic adapters for the shared Home contracts; expectations are never read by this runner.
public enum HomeVectorRunner {
    static func decode<T: Decodable>(_ type: T.Type, _ value: Any) throws -> T {
        try JSONDecoder().decode(type, from: JSONSerialization.data(withJSONObject: value, options: .fragmentsAllowed))
    }
    static func object<T: Encodable>(_ value: T) throws -> Any { try JSONSerialization.jsonObject(with: JSONEncoder().encode(value), options: .fragmentsAllowed) }
    static func unique(_ values: [String]) -> [String] { var seen = Set<String>(); return values.filter { seen.insert($0).inserted } }
    static func rows(_ input: [String: Any], wire: Bool) throws -> [HomeRow] {
        try (input["rows"] as! [[String: Any]]).map { row in
            let items: [MediaItem] = try (row["items"] as! [[String: Any]]).map { raw in
                if wire { return try decode(MediaItem.self, raw) }
                var item = MediaItem(id: raw["id"] as! String); item.seriesId = raw["seriesId"] as? String; return item
            }
            return HomeRow(id: row["key"] as! String, title: row["title"] as! String, items: items)
        }
    }
    public static func execute(operation op: String, input i: [String: Any]) throws -> Any {
        func text(_ key: String, _ fallback: String = "") -> String { i[key] as? String ?? fallback }
        func bool(_ key: String) -> Bool { i[key] as? Bool ?? false }
        func strings(_ key: String) -> [String] { i[key] as? [String] ?? [] }
        func prefs() throws -> HomePreferences { try decode(HomePreferences.self, i["preferences"] ?? [:]) }
        switch op {
        case "card-progress", "card-badge", "card-caption", "episode-code", "resume-trickplay":
            let item = try decode(MediaItem.self, i["item"]!)
            switch op {
            case "card-progress": return ["progress": item.cardProgress(override: i["override"] as? Double) as Any? ?? NSNull()]
            case "card-caption": return ["caption": item.cardCaption as Any? ?? NSNull()]
            case "episode-code": return ["code": item.episodeCode as Any? ?? NSNull()]
            case "card-badge":
                switch item.cardBadge {
                case nil: return ["badge": NSNull()]
                case .watched: return ["badge": "watched"]
                case .unplayed(let count): return ["badge": "unplayed", "label": count]
                }
            default:
                guard let frame = item.resumeFrame(preferredWidth: i["preferredWidth"] as? Int ?? 320) else { return ["target": NSNull()] }
                return ["sourceId": frame.source, "width": frame.tile.info.width, "sheet": frame.tile.sheet,
                        "column": frame.tile.column, "row": frame.tile.row, "positionMs": frame.position] as [String: Any]
            }
        case "library-art":
            let query = try decode(MediaItem.self, i["item"]!).libraryArtQuery
            let tiles = try (i["titles"] as? [[String: Any]] ?? []).map { try decode(MediaItem.self, $0) }
            return ["types": query?.types as Any? ?? NSNull(), "sortBy": query?.sortBy as Any? ?? NSNull(),
                    "tiles": Catalog.libraryArt(tiles).map { "\($0.itemId)/\($0.type)/\($0.tag)" }] as [String: Any]
        case "live-tv-offered":
            let info = try (i["info"] as? [String: Any]).map { try decode(LiveInfo.self, $0) }
            return LiveInfo.offered(info, to: i["userId"] as? String)
        case "blurhash":
            let hash = ArtworkBlurHash(text("hash"))
            func hex(_ color: Int) -> String { String(format: "#%06X", color) }
            return ["components": hash.map { [$0.columns, $0.rows] } as Any? ?? NSNull(),
                    "averageColor": hash?.averageColor.map(hex) as Any? ?? NSNull(),
                    "pixels": hash?.pixels(width: i["width"] as! Int, height: i["height"] as! Int)?.map(hex) as Any? ?? NSNull()] as [String: Any]
        case "hero-art", "hero-facts", "hero-summary", "home-hero-summary", "home-hero-shows-facts":
            let item = try decode(MediaItem.self, i["item"]!)
            let facts = item.heroFacts(nowMillis: (i["nowEpochMillis"] as? NSNumber)?.int64Value ?? 0)
            switch op {
            case "hero-art": return try ["backdrop": object(item.heroBackdrop), "logo": object(item.heroLogo)]
            case "hero-summary": return item.heroSummary as Any? ?? NSNull()
            case "home-hero-summary": return item.homeSummary as Any? ?? NSNull()
            case "home-hero-shows-facts": return item.showsHomeFacts(facts)
            default:
                return ["episodeCode": facts.episodeCode as Any? ?? NSNull(), "year": facts.year as Any? ?? NSNull(),
                        "runtime": facts.runtime as Any? ?? NSNull(), "officialRating": facts.officialRating as Any? ?? NSNull(),
                        "communityRating": facts.communityRating as Any? ?? NSNull(), "endsAtEpochMillis": facts.endsAtEpochMillis as Any? ?? NSNull()]
            }
        case "home-rows", "home-rows-captioned", "home-rows-so-far":
            let evidence = try decode(HomeWatchingEvidence.self, i["watchingEvidence"] ?? [:])
            return try Catalog.homeRowsSoFar(rows: rows(i, wire: op == "home-rows-captioned"), pending: Set(strings("pending")),
                                             preferences: prefs(), evidence: evidence).map { row -> [String: Any] in
                var result: [String: Any] = ["key": row.id, "ids": row.items.map(\.id)]
                if op == "home-rows-captioned" { result["title"] = row.title; result["captions"] = row.captions }
                return result
            }
        case "home-duplicate-ids":
            let rows = try rows(i, wire: true), ids = Catalog.homeDuplicateIds(rows: rows)
            return unique(rows.flatMap(\.items).map(\.id)).filter(ids.contains)
        case "home-card-subtitle": return try Catalog.homeCardSubtitle(item: decode(MediaItem.self, i["item"]!), caption: i["caption"] as? String, library: i["library"] as? String) as Any? ?? NSNull()
        case "detail-play-item": return try Catalog.detailPlayItem(item: decode(MediaItem.self, i["item"]!), nextUp: decode([MediaItem].self, i["nextUp"]!), episodes: decode([MediaItem].self, i["episodes"]!))?.id as Any? ?? NSNull()
        case "missing-item-label": return try Catalog.missingItemLabel(item: decode(MediaItem.self, i["item"]!), today: text("today")) as Any? ?? NSNull()
        case "home-preferences-document":
            let before = try decode([String: JSONValue].self, i["document"]!), p = try prefs(), after = try Catalog.homePreferencesDocument(before: before, preferences: p)
            var preserved = before.filter { $0.key != "CustomPrefs" }.allSatisfy { after[$0.key] == $0.value }
            if case .object(let custom) = before["CustomPrefs"], case .object(let updated) = after["CustomPrefs"] { preserved = preserved && custom.allSatisfy { updated[$0.key] == $0.value } }
            return ["preserved": preserved, "roundtrip": Catalog.readHomePreferences(document: after) == p]
        case "home-user-configuration":
            let libraries = try decode([MediaItem].self, i["libraries"]!), latest = try decode([String: [MediaItem]].self, i["latest"]!)
            let config = UserConfiguration(fields: try decode([String: JSONValue].self, i["configuration"] ?? [:]))
            let filtered = latest.filter { config.allowsLatest($0.key) }.mapValues(config.homeLatest)
            return Catalog.assembleHome(views: libraries, resume: [], nextUp: [], latest: filtered).map { row -> [String: Any] in
                ["key": row.id, "ids": (row.library ? config.homeLibraries(row.items) : row.items).map(\.id)]
            }
        case "home-landing":
            guard bool("ready"), !bool("applied") else { return NSNull() }
            let choice = text("selection")
            return choice == "libraries" || (choice.hasPrefix("library:") && strings("libraryIds").contains(String(choice.dropFirst(8)))) ? choice : "home"
        case "home-editor-pin-label":
            let pin = try decode(HomePin.self, i["pin"]!), rows = try rows(i, wire: false)
            return rows.first { $0.id == pin.key && !$0.items.isEmpty }?.title ?? "Pinned \(pin.kind.lowercased())"
        case "editor-visible-rows": return try Catalog.editableHomeKeys(keys: strings("keys"), preferences: prefs())
        case "editor-move-row": return Catalog.moveHomeRow(order: strings("order"), visible: strings("visible"), key: text("key"), delta: i["delta"] as! Int)
        case "editor-move-sequence":
            var p = HomePreferences(mergeWatching: false); p.order = strings("order")
            for delta in i["deltas"] as! [Int] { p.order = Catalog.moveHomeRow(order: p.order, visible: Catalog.editableHomeKeys(keys: strings("visible"), preferences: p), key: text("key"), delta: delta) }
            return p.order
        case "editor-row-hint":
            var parts: [String] = []; if !bool("shown") { parts.append("Hidden") }; if bool("moving") { parts.append(bool("tv") ? "Moving · Up/Down · OK to drop" : "Moving · Release to drop") }; return parts.joined(separator: " · ").nilIfEmpty as Any? ?? NSNull()
        case "named-picker-choices":
            let page = i["page"] as! [[String: Any]], current = i["current"] as! [[String: Any]]
            return unique(((text("term").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty && i["offset"] as? Int == 0 ? current : []) + page).map { $0["id"] as! String })
        case "named-picker-focus-target": return bool("editing") ? "search-field" : (!bool("hasChoices") && !bool("hasAny") ? "search" : (bool("hasAny") && (!bool("hasSelection") || !bool("hasChoices")) ? "any" : "choice"))
        case "restore-all-series": return Catalog.offersRestoreAllSeries(hidden: strings("hidden"), available: strings("available"))
        case "next-up-series-hint": return bool("shown") ? "Shown in Next up" : "Removed from Next up"
        case "home-pin-picker-support":
            let parts = [bool("pinned") ? "On your home" : nil, (i["count"] as? Int).map { titleCount($0, exact: true) }].compactMap { $0 }; return parts.joined(separator: " · ").nilIfEmpty as Any? ?? NSNull()
        case "reset-home-layout":
            var p = try prefs(); if bool("confirmed") { var reset = HomePreferences(); reset.libraries = p.libraries; p = reset }
            return try object(p)
        case "title-count-label": return titleCount(i["count"] as! Int, exact: i["exact"] as? Bool ?? true)
        case "resolution-summary": return resolutionSummary(text("resolution"))
        case "sort-direction-label": return bool("descending") ? "Descending" : "Ascending"
        case "home-editor-entry": return bool("preferencesReady")
        case "control-selection": return i["selected"] is Bool
        case "home-save-presentation": return bool("saving") ? (bool("tv") ? "progress" : "none") : (bool("retryable") && bool("hasMessage") ? "failure" : "none")
        case "home-retry-on-open": return bool("ready") && bool("retryable") && !bool("saving")
        case "library-filter-parameters": return filterParameters(i)
        case "library-filter-remove": return removing(i["filters"] as! [String: Any], key: text("key"))
        case "filter-constraint-label": return constraintLabel(i["filters"] as! [String: Any], key: text("key"))
        case "filter-presentation":
            let f = i["filters"] as! [String: Any], keys = constraintKeys(f), kind = ["movies": "movies", "tvshows": "shows", "music": "music"][text("collectionType")] ?? "titles"
            var result: [String: Any] = ["keys": keys, "active": !keys.isEmpty, "empty": "No \(kind) match these filters"]
            if let remove = i["remove"] as? String { result["remaining"] = constraintKeys(removing(f, key: remove)) }; return result
        case "home-pin-query":
            let kind = text("kind"), container = ["COLLECTION", "PLAYLIST"].contains(kind)
            var filters: [String: Any] = [:]
            if kind == "FAVORITES" { filters["favorite"] = true }; if kind == "GENRE" { filters["genre"] = text("value") }; if kind == "STUDIO" { filters["studio"] = text("value") }
            return ["parentId": container ? text("value") : "", "recursive": !container, "filters": filterParameters(filters)]
        case "library-browse-scope":
            if let type = ["movies": "Movie", "tvshows": "Series", "boxsets": "BoxSet"][text("collectionType")] { return ["recursive": true, "includeItemTypes": type] as [String: Any] }; return ["recursive": false]
        case "letter-jump":
            let letters = strings("sortNames").map(jumpLetter), all = ["#"] + (65...90).map { String(UnicodeScalar($0)!) }
            return ["index": letters.firstIndex(of: text("letter")) ?? -1, "available": all.filter(letters.contains)]
        case "collection-play-scope":
            if text("type") == "BoxSet" { return ["includeItemTypes": "Movie,Episode,Video", "recursive": true, "filtered": false] as [String: Any] }
            if ["CollectionFolder", "UserView"].contains(text("type")), text("collectionType") == "movies" { return ["includeItemTypes": "Movie", "recursive": true, "filtered": true] as [String: Any] }
            if ["CollectionFolder", "UserView"].contains(text("type")), text("collectionType") == "tvshows" { return ["includeItemTypes": "Episode", "recursive": true, "filtered": true] as [String: Any] }
            return NSNull()
        case "queue-limit": return 300
        case "home-notice":
            let notice = HomeNotice(unreachable: bool("unreachable"), error: i["error"] as? String, hasContent: bool("hasContent"),
                                    hasDownloads: bool("hasDownloads"), serverName: i["serverName"] as? String)
            return ["kind": notice.kind.rawValue, "text": notice.text as Any? ?? NSNull(), "watchDownloads": notice.watchDownloads, "retry": notice.retry]
        case "server-display-name":
            let server = try decode(Server.self, i["server"]!)
            return try server.displayName(among: decode([Server].self, i["all"]!)) as Any? ?? NSNull()
        case "home-row-destination":
            let key = text("key"); return (key == "libraries" ? "libraries" : (key.hasPrefix("latest:") && key.count > 7 ? "library:" + key.dropFirst(7) : nil)) as Any? ?? NSNull()
        default: throw ClientError.invalidResponse
        }
    }
    static func titleCount(_ count: Int, exact: Bool) -> String { count == 1 && exact ? "1 title" : "\(count)\(exact ? "" : "+") titles" }
    static func resolutionSummary(_ value: String) -> String { ["ANY": "Any", "SD": "SD", "HD": "HD", "FULL_HD": "Full HD", "UHD": "4K and above"][value] ?? "Any" }
    static func jumpLetter(_ name: String) -> String {
        guard let first = name.trimmingCharacters(in: .whitespacesAndNewlines).uppercased().first else { return "#" }
        if let base = CatalogRules.titleLetterGroups.first(where: { $0.value.contains(first) })?.key { return base }
        return first >= "A" && first <= "Z" ? String(first) : "#"
    }
    static func constraintKeys(_ f: [String: Any]) -> [String] {
        var keys: [String] = []
        func nonblank(_ key: String) -> Bool { !(f[key] as? String ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
        if nonblank("genre") { keys.append("genre") }; if f["year"] is Int { keys.append("year") }; if nonblank("officialRating") { keys.append("rating") }
        if f["unwatched"] as? Bool == true { keys.append("unwatched") }; if f["favorite"] as? Bool == true { keys.append("favorite") }; if let r = f["resolution"] as? String, r != "ANY" { keys.append("resolution") }
        if nonblank("personId") { keys.append("person") }; if nonblank("studio") { keys.append("studio") }; return keys
    }
    static func removing(_ f: [String: Any], key: String) -> [String: Any] {
        var result = f
        let field = ["rating": "officialRating", "person": "personId"][key] ?? key
        result[field] = nil; if key == "person" { result["personName"] = nil }; return result
    }
    static func constraintLabel(_ f: [String: Any], key: String) -> String {
        switch key {
        case "genre": return f["genre"] as? String ?? "Genre"
        case "year": return (f["year"] as? Int).map(String.init) ?? "Year"
        case "rating": return (f["officialRating"] as? String).map { "Rated \($0)" } ?? "Rating"
        case "unwatched": return "Unwatched"
        case "favorite": return "Favorites"
        case "resolution": return resolutionSummary(f["resolution"] as? String ?? "ANY")
        case "person": return constraintKeys(f).contains("person") ? ((f["personName"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines).nilIfEmpty ?? "Selected person") : "Selected person"
        case "studio": return f["studio"] as? String ?? "Studio"
        default: return "Filter"
        }
    }
    static func filterParameters(_ f: [String: Any]) -> [String: String] {
        var result: [String: String] = [:]
        for (field, query) in [("genre", "genres"), ("officialRating", "officialRatings"), ("personId", "personIds"), ("studio", "studios")] {
            if let value = f[field] as? String, !value.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { result[query] = value }
        }
        if let year = f["year"] as? Int { result["years"] = String(year) }; if f["unwatched"] as? Bool == true { result["isPlayed"] = "false" }; if f["favorite"] as? Bool == true { result["isFavorite"] = "true" }
        switch f["resolution"] as? String {
        case "SD": result["maxWidth"] = "719"
        case "HD": result["minWidth"] = "720"; result["maxWidth"] = "1919"
        case "FULL_HD": result["minWidth"] = "1920"; result["maxWidth"] = "3839"
        case "UHD": result["minWidth"] = "3840"
        default: break
        }; return result
    }
}
