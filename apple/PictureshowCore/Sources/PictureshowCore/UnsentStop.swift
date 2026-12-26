// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Where a viewer stopped, kept on this device until the server has taken it.
public struct UnsentStop: Codable, Equatable, Sendable {
    public let accountKey, itemID: String
    public let sourceID: String?
    /// Its season and show: marking one of those settles this title too.
    public let parents: [String]
    /// Whether it had its watched mark before this viewing. A film played again keeps that mark throughout.
    public let wasWatched: Bool?
    /// The server's date for it that this device already knew: as the viewing found it, then the one its own start set.
    public private(set) var dateBefore: String?
    /// What the player reports, and where the title starts again by the server's own rule.
    public let reportedTicks, placeTicks: Int64
    public let stoppedAt: Date
    /// PLAY-18: moving on finished it, though its place alone may not say so to the server. Absent in what earlier versions kept.
    public private(set) var completes: Bool?

    public init(accountKey: String, itemID: String, sourceID: String?, reportedTicks: Int64, placeTicks: Int64, parents: [String] = [], wasWatched: Bool = false, dateBefore: String? = nil, stoppedAt: Date = Date(), completes: Bool = false) {
        self.completes = completes ? true : nil
        self.accountKey = accountKey; self.itemID = itemID; self.sourceID = sourceID; self.parents = parents; self.wasWatched = wasWatched; self.dateBefore = dateBefore
        self.reportedTicks = max(0, reportedTicks); self.placeTicks = max(0, placeTicks); self.stoppedAt = stoppedAt
    }

    private static func instant(_ text: String?) -> Int64? { (text?.trimmingCharacters(in: .whitespacesAndNewlines)).flatMap(LiveRules.instant) }

    /// False once the title was started or marked anywhere after this stop: the newer viewing counts (OFF-08). Starting a
    /// title moves its date; its progress, a stop and a mark by hand don't. A date this device knew is no news, even one past
    /// the stop, where the server's clock is ahead; a mark that is new on such a date was made by hand.
    public func stands(over server: ItemUserData) -> Bool {
        let theirs = Self.instant(server.lastPlayedDate)
        guard theirs != Self.instant(dateBefore) else { return !(server.played && wasWatched == false) }
        return theirs.map { $0 <= Int64(stoppedAt.timeIntervalSince1970 * 1000) } ?? true
    }

    /// This device's own start set that date. An answer that comes late never takes back a later one.
    public func knowing(_ date: String?) -> UnsentStop {
        guard let theirs = Self.instant(date), theirs > Self.instant(dateBefore) ?? .min else { return self }
        var copy = self; copy.dateBefore = date; return copy
    }

    /// The same stop, whatever became known since.
    public func isSame(_ other: UnsentStop?) -> Bool { other?.stoppedAt == stoppedAt && other?.itemID == itemID && other?.accountKey == accountKey && other?.reportedTicks == reportedTicks }

    public var report: [String: Any] {
        var body: [String: Any] = ["ItemId": itemID, "PositionTicks": reportedTicks, "Failed": false]
        if let sourceID { body["MediaSourceId"] = sourceID }
        return body
    }
}
