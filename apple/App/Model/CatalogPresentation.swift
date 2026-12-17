// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import PictureshowCore

/// All entry points share the same availability decision, including context menus and returning pages.
enum CatalogPresentation {
    static func offersPlayback(_ item: MediaItem) -> Bool {
        !item.isMissing && ["Movie", "Episode", "Video", "MusicVideo", "Recording"].contains(item.type)
    }

    static func offersRestart(_ item: MediaItem) -> Bool {
        offersPlayback(item) && item.isResumable
    }

    /// PLAY-17: on the page a finished viewing returned to, a film or episode's Play reads "Play again" and starts at
    /// the beginning; a series or season keeps naming the episode it plays.
    static func playLabel(container: MediaItem, target: MediaItem, finished: Bool = false) -> String {
        if finished && !["Series", "Season"].contains(container.type) { return "Play again" }
        let verb = target.isResumable ? "Resume" : "Play"
        if ["Series", "Season"].contains(container.type) {
            return "\(verb) \(target.episodeLabel) · \(target.name)"
        }
        return verb
    }

    static func missingLabel(_ item: MediaItem, now: Date = Date()) -> String? {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return Catalog.missingItemLabel(item: item, today: formatter.string(from: now))
    }
}

/// PLAY-17: the last viewing that played a film or a series' last episode to its end. `serial` orders it against detail
/// pages: only a page that was already open under the player is the page the viewer returns to.
struct FinishedViewings: Equatable {
    struct Viewing: Equatable {
        let serial: Int
        let relatedIDs: Set<String>
        let title: String?
    }
    private(set) var serial = 0
    private(set) var last: Viewing?

    /// The player calls this at a natural end with nothing to play next, before it closes.
    mutating func finished(_ item: MediaItem) {
        serial += 1
        last = Viewing(serial: serial, relatedIDs: Set([item.id, item.seriesId, item.seasonId].compactMap { $0 }), title: item.name)
    }

    /// The line belongs to that return only: leaving the page (its `detailID`) or starting another viewing (nil) ends it.
    mutating func clear(detailID: String? = nil) {
        guard let last, detailID == nil || last.relatedIDs.contains(detailID!) else { return }
        self.last = nil
    }

    /// "Finished. You watched {title} to the end." for a page about `detailID` that opened at `arrival` (the serial then).
    func line(detailID: String, arrival: Int) -> String? {
        guard let last, last.serial > arrival, last.relatedIDs.contains(detailID) else { return nil }
        return DetailFeedback.playbackFinishedLine(title: last.title)
    }
}

/// Display only (core `DetailReturn`): where this device's player stopped items whose stop report is on its way, so the
/// page the viewer returns to shows that stop from its first frame ("Resume", the watched mark, the episode's progress)
/// instead of its pre-playback read, and never rewrites itself to the old state and back. A read that started before
/// the report landed keeps the prediction; a read started after it shows the server's answer as it is.
struct ReturnStops: Equatable {
    struct Entry: Equatable {
        let token: Int
        let stop: ReportedStop
        /// The episode that follows it, as the player knew it: a series page names it once this one shows watched.
        var next: MediaItem? = nil
        /// The first catalog revision whose reads follow the landed report; nil while the report is on its way.
        var landedRevision: Int?
        /// The report finished without the server taking it; see `landed`.
        var unconfirmed = false
    }
    private(set) var entries: [String: Entry] = [:]
    private var tokens = 0

    /// The player armed its stop report for `itemID`; the token settles this report and no later one.
    mutating func reported(itemID: String, stop: ReportedStop, next: MediaItem? = nil) -> Int {
        tokens += 1
        entries[itemID] = Entry(token: tokens, stop: stop, next: next, landedRevision: nil)
        return tokens
    }

    /// The report finished: reads from `revision` on are the server's answer. Not `acknowledged` (the report failed, or
    /// a download's stop only reached its local outbox): the stop stays this device's best knowledge, over every read,
    /// until the server says something newer (`superseded`) or the viewer changes the item here (`viewerChanged`).
    mutating func landed(itemID: String, token: Int, revision: Int, acknowledged: Bool = true) {
        guard entries[itemID]?.token == token else { return }
        guard acknowledged else { entries[itemID]?.unconfirmed = true; return }
        entries[itemID]?.landedRevision = revision
        // Settled entries older than this one's read can no longer apply to a fresh read; keep the map small.
        entries = entries.filter { $0.value.landedRevision.map { $0 >= revision } ?? true }
    }

    /// The server said something newer about these items (a socket user-data change: a download's outbox synced, another
    /// device played it): their unconfirmed stops end. Ids compare without dashes or case.
    mutating func superseded(_ ids: [String]) {
        let changed = Set(ids.map(Self.normalized))
        entries = entries.filter { !($0.value.unconfirmed && changed.contains(Self.normalized($0.key))) }
    }

    /// The viewer changed the item here (watched, favorite): the server's answer replaces an unconfirmed stop.
    mutating func viewerChanged(_ id: String) {
        if entries[id]?.unconfirmed == true { entries[id] = nil }
    }

    private static func normalized(_ id: String) -> String { id.replacingOccurrences(of: "-", with: "").lowercased() }

    /// Whether a read of `id` made at `readRevision` predates its stop report's landing.
    func pending(_ id: String, readRevision: Int) -> Bool {
        guard let entry = entries[id] else { return false }
        return entry.landedRevision.map { readRevision < $0 } ?? true
    }

    func shown(_ item: MediaItem, readRevision: Int) -> MediaItem {
        guard let entry = entries[item.id] else { return item }
        var shown = item
        shown.userData = DetailReturn.displayedUserData(server: item.userData, reported: entry.stop,
                                                        reportPending: pending(item.id, readRevision: readRevision))
        return shown
    }

    func shown(_ items: [MediaItem], readRevision: Int) -> [MediaItem] {
        entries.isEmpty ? items : items.map { shown($0, readRevision: readRevision) }
    }

    /// A Detail page's content as read at `content.readRevision`: its item, Next up and episodes with any pending stop,
    /// and a season whose every episode now shows watched shown watched.
    func shown(_ content: DetailContent) -> DetailContent {
        guard !entries.isEmpty else { return content }
        let revision = content.readRevision
        var shown = content
        shown.item = self.shown(content.item, readRevision: revision)
        shown.nextUp = content.nextUp.map { self.shown($0, readRevision: revision) }
        // A series whose Next up the viewer just finished names the episode after it, as the server's answer will.
        if content.item.type == "Series", let finished = shown.nextUp, finished.userData.played,
           pending(finished.id, readRevision: revision), let next = entries[finished.id]?.next, next.seriesId == content.item.id {
            shown.nextUp = self.shown(next, readRevision: revision)
        }
        shown.episodes = self.shown(content.episodes, readRevision: revision)
        shown.item = DetailReturn.seasonShownWatched(season: shown.item, episodes: shown.episodes,
                                                     reportPending: content.episodes.contains { pending($0.id, readRevision: revision) })
        return shown
    }
}
