// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

private extension String {
    var trimmedDetail: String { trimmingCharacters(in: .whitespacesAndNewlines) }
    var nonblankDetail: String? { trimmedDetail.isEmpty ? nil : self }
}

private struct CatalogDate {
    let year, month, day: Int
    static let months = ["January", "February", "March", "April", "May", "June", "July", "August",
                         "September", "October", "November", "December"]

    init?(_ raw: String) {
        let parts = raw.trimmedDetail.prefix(10).split(separator: "-")
        guard parts.count == 3, parts.map(\.count) == [4, 2, 2],
              parts.allSatisfy({ $0.allSatisfy(\.isNumber) }),
              let y = Int(parts[0]), y > 1, let m = Int(parts[1]), (1...12).contains(m),
              let d = Int(parts[2]), (1...31).contains(d) else { return nil }
        year = y
        month = m
        day = d
    }

    func label(short: Bool = false) -> String {
        let name = Self.months[month - 1]
        return "\(short ? String(name.prefix(3)) : name) \(day), \(year)"
    }

    func age(at date: CatalogDate) -> Int {
        date.year - year - ((date.month, date.day) < (month, day) ? 1 : 0)
    }
}

extension MediaItem {
    fileprivate var detailYear: Int? { productionYear ?? premiereDate.flatMap(CatalogDate.init)?.year }
    public var airDateLabel: String? { premiereDate.flatMap(CatalogDate.init)?.label(short: true) }
    public var nextCaption: String {
        guard type == "Episode", let marker = episodeMarker else { return "Next" }
        return "Next · " + marker
    }

    public var seriesYears: String? {
        guard let start = detailYear else { return nil }
        if type == "Series" {
            if recordingStatus == "Continuing" { return "\(start) – present" }
            if recordingStatus == "Ended", let end = recordingEndDate.flatMap(CatalogDate.init)?.year, end > start {
                return "\(start) – \(end)"
            }
        }
        return String(start)
    }

    public var seriesNetwork: String? { studios.first { $0.name.nonblankDetail != nil }?.name }

    public func personFacts(today: String) -> String? {
        let place = productionLocations.compactMap { $0.trimmedDetail.nilIfEmpty }.first
        let life: String?
        switch (premiereDate.flatMap(CatalogDate.init), recordingEndDate.flatMap(CatalogDate.init)) {
        case let (born?, died?): life = "\(born.label()) – \(died.label()) (aged \(born.age(at: died)))"
        case let (born?, nil): life = "Born \(born.label())" + (CatalogDate(today).map { " (age \(born.age(at: $0)))" } ?? "")
        case let (nil, died?): life = "Died " + died.label()
        default: life = nil
        }
        return [life, place].compactMap { $0 }.joined(separator: " · ").nilIfEmpty
    }

    private static let coded = try! NSRegularExpression(pattern: #"^\s*[sS](\d{1,4})[ ._-]?[eE](\d{1,7})(?!\d)\s*(?:[-–—:_|]\s*)?(?=\S)"#)
    private static let dated = try! NSRegularExpression(pattern: #"^\s*(\d{4})[-.](\d{2})[-.](\d{2})\s*(?:[-–—:_|]\s*)?(?=\S)"#)

    /// Only strip a leading file code or date when the metadata confirms it.
    public var displayEpisodeTitle: String {
        guard type == "Episode" else { return name }
        func stripping(_ regex: NSRegularExpression, values: [Int]) -> String? {
            let text = name as NSString
            guard let match = regex.firstMatch(in: name, range: NSRange(location: 0, length: text.length)) else { return nil }
            for (index, number) in values.enumerated() {
                if Int(text.substring(with: match.range(at: index + 1))) != number { return nil }
            }
            return text.substring(from: NSMaxRange(match.range)).trimmedDetail.nilIfEmpty
        }
        if let season = parentIndexNumber, let episode = indexNumber,
           let title = stripping(Self.coded, values: [season, episode]) { return title }
        guard let date = premiereDate.flatMap(CatalogDate.init) else { return name }
        return stripping(Self.dated, values: [date.year, date.month, date.day]) ?? name
    }

    /// An episode's number where it means something to a viewer: not a date in disguise.
    public var episodeNumber: Int? {
        guard let number = indexNumber, (1..<1000).contains(number), episodeCode != nil else { return nil }
        return number
    }

    /// CAT-06b: an episode where its season is named already ("4. Code of Honor"); one numbered by date is its title alone.
    public var numberedEpisodeTitle: String {
        [episodeNumber.map(String.init), displayEpisodeTitle].compactMap { $0 }.joined(separator: ". ")
    }

    public enum ChapterArt: String, Sendable {
        case chapterImage = "ChapterImage", trickplay = "Trickplay", quietTile = "QuietTile"
    }

    public func chapterArtSource(at index: Int) -> ChapterArt {
        guard chapters.indices.contains(index) else { return .quietTile }
        let chapter = chapters[index]
        if chapter.imageTag?.nonblankDetail != nil { return .chapterImage }
        guard let source = trickplay[id] != nil ? id : (trickplay.count == 1 ? trickplay.keys.first : nil),
              let info = PlaybackExtras.chooseTrickplay(item: self, mediaSourceID: source, preferredWidth: 320),
              PlaybackExtras.trickplayTile(info, positionMs: chapter.startMs) != nil else { return .quietTile }
        return .trickplay
    }

    public var chapterRowTimesOnly: Bool {
        !chapters.isEmpty && chapters.indices.allSatisfy { chapterArtSource(at: $0) == .quietTile }
    }

    public var chapterFallbackBackdrop: HeroImage? {
        HeroImage(id, "Backdrop", backdropImageTags.first)
            ?? HeroImage(parentBackdropItemId?.nonblankDetail, "Backdrop", parentBackdropImageTags.first)
    }
}

extension PersonCredit {
    public var credit: String? {
        func known(_ value: String?) -> String? {
            guard let value = value?.trimmedDetail.nilIfEmpty, value.lowercased() != "unknown" else { return nil }
            return value
        }
        if let role = known(role) { return role }
        guard let type = known(type) else { return nil }
        return Self.kind(type)
    }

    /// A Jellyfin person type in words: "GuestStar" is "Guest star".
    private static func kind(_ type: String) -> String {
        switch type {
        case "Actor": return tr("Actor")
        case "GuestStar": return tr("Guest star")
        // For translators: a film's director, under their name.
        case "Director": return tr("Director")
        case "Writer": return tr("Writer")
        // For translators: a film's or record's producer, under their name.
        case "Producer": return tr("Producer")
        // For translators: who thought up a show, under their name.
        case "Creator": return tr("Creator")
        case "Composer": return tr("Composer")
        // For translators: who leads an orchestra, under their name.
        case "Conductor": return tr("Conductor")
        case "Lyricist": return tr("Lyricist")
        case "Arranger": return tr("Arranger")
        // For translators: a sound engineer, under their name.
        case "Engineer": return tr("Engineer")
        // For translators: who mixes a record's sound, under their name.
        case "Mixer": return tr("Mixer")
        // For translators: who made a remix, under their name.
        case "Remixer": return tr("Remixer")
        case "Artist": return tr("Artist")
        case "AlbumArtist": return tr("Album artist")
        case "Author": return tr("Author")
        case "Illustrator": return tr("Illustrator")
        // For translators: who draws a comic in pencil, under their name.
        case "Penciller": return tr("Penciller")
        // For translators: who inks a comic's drawings, under their name.
        case "Inker": return tr("Inker")
        // For translators: who colors a comic, under their name.
        case "Colorist": return tr("Colorist")
        // For translators: who letters a comic, under their name.
        case "Letterer": return tr("Letterer")
        // For translators: who drew a book's or comic's cover, under their name.
        case "CoverArtist": return tr("Cover artist")
        // For translators: who edited a film, under their name.
        case "Editor": return tr("Editor")
        case "Translator": return tr("Translator")
        // A kind newer than this app, in the server's own word.
        default:
            let words = type.replacingOccurrences(of: #"(?<=[a-z])(?=[A-Z])"#, with: " ", options: .regularExpression).lowercased()
            return words.prefix(1).uppercased() + words.dropFirst()
        }
    }
}

public struct ChapterCard: Sendable {
    public let index: Int
    public let name, start: String
    public let startTicks: Int64
}

extension Catalog {
    /// Asking YouTube for a trailer still would tell it which titles somebody looks at; the app contacts it only when opened.
    public static func trailerThumbnail(_ url: String) -> String? { nil }

    /// What a card of an online trailer stands on: the title's second backdrop, as the first is already behind its page.
    public static func trailerBackdrop(_ item: MediaItem) -> HeroImage? {
        item.backdropImageTags.count > 1 ? HeroImage(item.id, "Backdrop/1", item.backdropImageTags[1]) : nil
    }

    public static func chapterCards(_ chapters: [Chapter]) -> [ChapterCard] {
        guard chapters.count > 1 else { return [] }
        return chapters.enumerated().map { index, chapter in
            let seconds = chapter.startMs / 1000
            let minutes = seconds % 3600 / 60
            let start = seconds >= 3600 ? String(format: "%lld:%02lld:%02lld", seconds / 3600, minutes, seconds % 60)
                                       : String(format: "%lld:%02lld", minutes, seconds % 60)
            return ChapterCard(index: index, name: chapter.name.trimmedDetail.nilIfEmpty ?? "Chapter \(index + 1)",
                               start: start, startTicks: max(0, chapter.startTicks))
        }
    }

    public static func filmographyRows(_ items: [MediaItem]) -> [HomeRow] {
        let episodes = items.filter { $0.type == "Episode" }
        var seen = Set<String>()
        var shows = items.filter { $0.type == "Series" && seen.insert($0.id).inserted }
        let byShow = Dictionary(grouping: episodes.filter { $0.seriesId?.nonblankDetail != nil }) { $0.seriesId! }
        for id in episodes.compactMap(\.seriesId) where seen.insert(id).inserted {
            guard let credits = byShow[id], let first = credits.first else { continue }
            let name = credits.compactMap { $0.seriesName?.nonblankDetail }.first ?? first.name
            var show = MediaItem(id: id, name: name, type: "Series")
            show.productionYear = credits.compactMap(\.detailYear).max()
            show.imageTags["Primary"] = credits.compactMap(\.seriesPrimaryImageTag).first
            shows.append(show)
        }
        let captions = byShow.mapValues { $0.count == 1 ? "1 episode" : "\($0.count) episodes" }
        let rows = [("Movies", items.filter { $0.type == "Movie" }), ("Shows", shows),
                    ("Episodes", episodes.filter { $0.seriesId?.nonblankDetail == nil }),
                    ("More", items.filter { !["Movie", "Series", "Episode"].contains($0.type) })]
        return rows.filter { !$0.1.isEmpty }.map { title, group in
            let ordered = group.sorted {
                let a = $0.detailYear ?? Int.min, b = $1.detailYear ?? Int.min
                return a != b ? a > b : ($0.sortName ?? $0.name).utf16.lexicographicallyPrecedes(($1.sortName ?? $1.name).utf16)
            }
            return HomeRow(id: title, title: title, items: ordered, captions: title == "Shows" ? captions : [:])
        }
    }
}
