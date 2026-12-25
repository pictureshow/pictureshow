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
                case .titles(let count): return ["badge": "titles", "label": count]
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
        case "watched-since":
            return try WatchingRemoval.watchedSince(decode(ItemUserData.self, i["before"]!), decode(ItemUserData.self, i["now"]!))
        case "watching-removal":
            return try object(WatchingRemoval(decode(MediaItem.self, i["item"]!), showLastWatched: i["showLastWatched"] as? String))
        case "home-card-caption":
            return try Catalog.homeCardCaption(row: text("row"), item: decode(MediaItem.self, i["item"]!), caption: i["caption"] as? String) as Any? ?? NSNull()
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
            return HomeEditor.rowHint(shown: bool("shown"), moving: bool("moving"), tv: bool("tv")) as Any? ?? NSNull()
        case "named-picker-choices":
            func items(_ key: String) -> [MediaItem] {
                (i[key] as! [[String: Any]]).map { MediaItem(id: $0["id"] as! String, name: $0["name"] as? String ?? "") }
            }
            return HomeEditor.choices(current: items("current"), page: items("page"), term: text("term"), offset: i["offset"] as! Int).map(\.id)
        case "named-picker-focus-target":
            return HomeEditor.focusTarget(hasChoices: bool("hasChoices"), hasAny: bool("hasAny"), hasSelection: bool("hasSelection"), editing: bool("editing"))
        case "restore-all-series": return Catalog.offersRestoreAllSeries(hidden: strings("hidden"), available: strings("available"))
        case "next-up-series-hint": return HomeEditor.nextUpHint(shown: bool("shown"))
        case "home-pin-picker-support": return HomeEditor.pinSupport(pinned: bool("pinned"), count: i["count"] as? Int) as Any? ?? NSNull()
        case "reset-home-layout": return try object(HomeEditor.reset(prefs(), confirmed: bool("confirmed")))
        case "title-count-label": return HomeEditor.titleCount(i["count"] as! Int, exact: i["exact"] as? Bool ?? true)
        case "resolution-summary": return (LibraryFilters.Resolution(rawValue: text("resolution")) ?? .any).summary
        case "sort-direction-label": return HomeEditor.sortDirection(descending: bool("descending"))
        case "home-editor-entry": return HomeEditor.canOpen(preferencesReady: bool("preferencesReady"))
        case "control-selection": return HomeEditor.hasSelection(i["selected"] as? Bool)
        case "home-save-presentation":
            return HomeEditor.savePresentation(tv: bool("tv"), saving: bool("saving"), retryable: bool("retryable"), hasMessage: bool("hasMessage"))
        case "home-retry-on-open": return HomeEditor.retryOnOpen(ready: bool("ready"), retryable: bool("retryable"), saving: bool("saving"))
        case "library-filter-parameters": return try decode(LibraryFilters.self, i).parameters
        case "library-filter-query": return try decode(LibraryFilters.self, i["filters"]!).parameters(shows: bool("shows"))
        case "filter-languages":
            return try object(LanguageFacet.languages(decode([LanguageFacet].self, i["facets"]!), label: PlaybackTrackLabels.language))
        case "library-filter-remove": return try object(decode(LibraryFilters.self, i["filters"]!).withoutConstraint(text("key")))
        case "filter-constraint-label": return try decode(LibraryFilters.self, i["filters"]!).constraintLabel(text("key"))
        case "filter-presentation":
            let filters = try decode(LibraryFilters.self, i["filters"]!)
            var result: [String: Any] = ["keys": filters.constraintKeys, "active": !filters.constraintKeys.isEmpty,
                                         "empty": LibraryFilters.emptyLabel(collectionType: text("collectionType"))]
            if let remove = i["remove"] as? String { result["remaining"] = filters.withoutConstraint(remove).constraintKeys }
            return result
        case "home-pin-query":
            let pin = HomePin(kind: text("kind"), value: text("value")).query
            return ["parentId": pin.parentID, "recursive": pin.recursive, "filters": pin.filters.parameters] as [String: Any]
        case "library-browse-scope":
            let scope = Catalog.libraryBrowseScope(text("collectionType"))
            var result: [String: Any] = ["recursive": scope.recursive]
            result["includeItemTypes"] = scope.includeItemTypes
            return result
        case "letter-jump":
            let jump = Catalog.letterJump(sortNames: strings("sortNames"), letter: text("letter"))
            return ["index": jump.index, "available": jump.available] as [String: Any]
        case "collection-play-scope":
            guard let scope = Catalog.collectionPlayScope(type: text("type"), collectionType: text("collectionType")) else { return NSNull() }
            return ["includeItemTypes": scope.includeItemTypes, "recursive": scope.recursive, "filtered": scope.filtered] as [String: Any]
        case "queue-limit": return Catalog.queueLimit
        case "home-notice":
            let reach = try (i["reach"] as? String).map { raw -> ServerReach in
                guard let value = ServerReach(rawValue: raw) else { throw ClientError.invalidResponse }
                return value
            }
            let notice = HomeNotice(unreachable: bool("unreachable"), error: i["error"] as? String, hasContent: bool("hasContent"),
                                    hasDownloads: bool("hasDownloads"), serverName: i["serverName"] as? String,
                                    reach: reach, device: i["device"] as? String ?? "this device")
            return ["kind": notice.kind.rawValue, "text": notice.text as Any? ?? NSNull(), "watchDownloads": notice.watchDownloads, "retry": notice.retry]
        case "server-display-name":
            let server = try decode(Server.self, i["server"]!)
            return try server.displayName(among: decode([Server].self, i["all"]!)) as Any? ?? NSNull()
        case "home-row-destination": return Catalog.homeRowDestination(text("key")) as Any? ?? NSNull()
        default: throw ClientError.invalidResponse
        }
    }
}
