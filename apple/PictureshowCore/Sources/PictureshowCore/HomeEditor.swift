// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum HomeEditor {
    public static func canOpen(preferencesReady: Bool) -> Bool { preferencesReady }
    public static func hasSelection(_ selected: Bool?) -> Bool { selected != nil }
    public static func sortDirection(descending: Bool) -> String { descending ? tr("Descending") : tr("Ascending") }
    public static func nextUpHint(shown: Bool) -> String { shown ? tr("Shown in Next up") : tr("Removed from Next up") }

    public static func rowHint(shown: Bool, moving: Bool, tv: Bool) -> String? {
        var parts: [String] = []
        if !shown { parts.append(tr("Hidden")) }
        if moving { parts.append(tv ? tr("Moving · Up/Down · OK to drop") : tr("Moving · Release to drop")) }
        return parts.joined(separator: " · ").nilIfEmpty
    }

    public static func pinSupport(pinned: Bool, count: Int?) -> String? {
        [pinned ? tr("On your home") : nil, count.map { titleCount($0) }].compactMap { $0 }
            .joined(separator: " · ").nilIfEmpty
    }

    public static func titleCount(_ count: Int, exact: Bool = true) -> String {
        exact ? trn(count, "{n} title", "{n} titles") : trn(count, "{n}+ titles", "{n}+ titles")
    }

    public static func choices(current: [MediaItem], page: [MediaItem], term: String, offset: Int) -> [MediaItem] {
        let includeCurrent = offset == 0 && term.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        var seen = Set<String>()
        return ((includeCurrent ? current : []) + page).filter { seen.insert($0.id).inserted }
    }

    public static func focusTarget(hasChoices: Bool, hasAny: Bool, hasSelection: Bool, editing: Bool) -> String {
        if editing { return "search-field" }
        if !hasChoices && !hasAny { return "search" }
        if hasAny && (!hasSelection || !hasChoices) { return "any" }
        return "choice"
    }

    public static func reset(_ preferences: HomePreferences, confirmed: Bool) -> HomePreferences {
        guard confirmed else { return preferences }
        var fresh = HomePreferences()
        fresh.libraries = preferences.libraries
        return fresh
    }

    public static func savePresentation(tv: Bool, saving: Bool, retryable: Bool, hasMessage: Bool) -> String {
        if saving { return tv ? "progress" : "none" }
        return retryable && hasMessage ? "failure" : "none"
    }

    public static func retryOnOpen(ready: Bool, retryable: Bool, saving: Bool) -> Bool { ready && retryable && !saving }
}

extension HomePin {
    public var query: (parentID: String, recursive: Bool, itemTypes: String?, limit: Int, filters: LibraryFilters) {
        let container = kind == "COLLECTION" || kind == "PLAYLIST"
        var filters = LibraryFilters()
        if kind == "FAVORITES" { filters.favorite = true }
        if kind == "GENRE" { filters.genre = value }
        if kind == "STUDIO" { filters.studio = value }
        return (container ? value : "", !container, container ? nil : "Movie,Series", 24, filters)
    }
}

extension LibraryFilters.Resolution {
    public var summary: String {
        switch self {
        // For translators: any picture resolution.
        case .any: return trIn("resolution", "Any")
        case .sd: return "SD"
        case .hd: return "HD"
        case .fullHD: return tr("Full HD")
        case .uhd: return tr("4K and above")
        }
    }
}

extension LibraryFilters {
    private func populated(_ value: String?) -> Bool {
        value?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
    }

    public var constraintKeys: [String] {
        var keys: [String] = []
        if populated(genre) { keys.append("genre") }
        if year != nil { keys.append("year") }
        if populated(officialRating) { keys.append("rating") }
        if unwatched == true { keys.append("unwatched") }
        if inProgress == true { keys.append("in-progress") }
        if watched == true { keys.append("watched") }
        if favorite == true { keys.append("favorite") }
        if (resolution ?? .any) != .any { keys.append("resolution") }
        if populated(personId) { keys.append("person") }
        if populated(studio) { keys.append("studio") }
        if populated(tag) { keys.append("tag") }
        if audio != nil { keys.append("audio") }
        if subtitles != nil { keys.append("subtitles") }
        if hasSubtitles == true { keys.append("has-subtitles") }
        if hasTrailer == true { keys.append("has-trailer") }
        if hasExtras == true { keys.append("has-extras") }
        if status != nil { keys.append("status") }
        return keys
    }

    public func withoutConstraint(_ key: String) -> Self {
        var copy = self
        switch key {
        case "genre": copy.genre = nil
        case "year": copy.year = nil
        case "rating": copy.officialRating = nil
        case "unwatched": copy.unwatched = false
        case "favorite": copy.favorite = false
        case "resolution": copy.resolution = .any
        case "person": copy.personId = nil; copy.personName = nil
        case "studio": copy.studio = nil
        case "in-progress": copy.inProgress = false
        case "watched": copy.watched = false
        case "tag": copy.tag = nil
        case "audio": copy.audio = nil
        case "subtitles": copy.subtitles = nil
        case "has-subtitles": copy.hasSubtitles = false
        case "has-trailer": copy.hasTrailer = false
        case "has-extras": copy.hasExtras = false
        case "status": copy.status = nil
        default: break
        }
        return copy
    }

    public func constraintLabel(_ key: String) -> String {
        switch key {
        case "genre": return genre ?? tr("Genre")
        case "year": return year.map(String.init) ?? tr("Year")
        case "rating": return officialRating.map { tr("Rated {rating}", ["rating": $0]) } ?? tr("Rating")
        // For translators: a filter: titles not watched yet.
        case "unwatched": return tr("Unwatched")
        case "favorite": return tr("Favorites")
        case "resolution": return (resolution ?? .any).summary
        case "person":
            if populated(personId), let personName, populated(personName) { return personName }
            return tr("Selected person")
        case "studio": return studio ?? tr("Studio")
        case "in-progress": return tr("In progress")
        case "watched": return tr("Watched")
        case "tag": return tag ?? tr("Tag")
        case "audio": return tr("{language} audio", ["language": audio?.name ?? ""])
        case "subtitles": return tr("{language} subtitles", ["language": subtitles?.name ?? ""])
        case "has-subtitles": return tr("Has subtitles")
        case "has-trailer": return tr("Has a trailer")
        case "has-extras": return tr("Has extras")
        // For translators: whether a show is over or new episodes still come.
        case "status": return status == .ended ? tr("Ended") : tr("Still running")
        // For translators: the name of a filter on a library.
        default: return tr("Filter")
        }
    }

    public static func emptyLabel(collectionType: String?) -> String {
        switch collectionType {
        case "movies": return tr("No movies match these filters")
        case "tvshows": return tr("No shows match these filters")
        case "music": return tr("No music matches these filters")
        default: return tr("No titles match these filters")
        }
    }

    public var parameters: [String: String] { parameters(shows: false) }
    public func parameters(shows: Bool) -> [String: String] {
        Dictionary(uniqueKeysWithValues: query(shows: shows).compactMap { item in item.value.map { (item.name, $0) } })
    }
}

extension Catalog {
    public static func homeRowDestination(_ key: String) -> String? {
        if key == "libraries" { return key }
        guard key.hasPrefix("latest:"), key.count > 7 else { return nil }
        return "library:" + key.dropFirst(7)
    }

    public static func libraryBrowseScope(_ collectionType: String?) -> (recursive: Bool, includeItemTypes: String?) {
        let types = ["movies": "Movie", "tvshows": "Series", "boxsets": "BoxSet"][collectionType ?? ""]
        return (types != nil, types)
    }

    public static let queueLimit = 300
    public static func collectionPlayScope(type: String, collectionType: String?) -> (includeItemTypes: String, recursive: Bool, filtered: Bool)? {
        if type == "BoxSet" { return ("Movie,Episode,Video", true, false) }
        guard type == "CollectionFolder" || type == "UserView" else { return nil }
        switch collectionType {
        case "movies": return ("Movie", true, true)
        case "tvshows": return ("Episode", true, true)
        default: return nil
        }
    }

    public static func jumpLetter(_ name: String) -> String {
        guard let initial = name.unicodeScalars.first(where: { !$0.properties.isWhitespace }) else { return "#" }
        let upper = String(initial).uppercased()
        guard upper.utf16.count == 1, let first = upper.first else { return "#" }
        if let base = CatalogRules.titleLetterGroups.first(where: { $0.value.contains(first) })?.key { return base }
        return first >= "A" && first <= "Z" ? upper : "#"
    }

    public static func letterJump(sortNames: [String], letter: String) -> (index: Int, available: [String]) {
        let letters = sortNames.map(jumpLetter)
        let present = Set(letters)
        let rail = ["#"] + (65...90).map { String(UnicodeScalar($0)!) }
        return (letters.firstIndex(of: letter) ?? -1, rail.filter(present.contains))
    }
}
