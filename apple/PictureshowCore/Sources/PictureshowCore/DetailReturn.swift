// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Where this device's player stopped an item, as its stop report said: `positionTicks` for a stop partway, or `ended`
/// at a natural end. Display only; the report itself is the player's.
public struct ReportedStop: Equatable, Sendable {
    public var positionTicks: Int64
    public var ended: Bool
    public init(positionTicks: Int64, ended: Bool) { self.positionTicks = positionTicks; self.ended = ended }
}

/// What a Detail page shows on return from the player while its stop report is on its way (core DetailFeedback.kt;
/// vectors `stop-rule`, `reported-stop`, `season-watched-shown`).
public enum DetailReturn {
    private static let ticksPerSecond: Int64 = 10_000_000

    /// The stop as the server will most likely record it (Jellyfin's default video rule: MinResumePct 5, MaxResumePct
    /// 90, MinResumeDurationSeconds 300), so a page doesn't show "Resume from 0:57" only to flip to watched. Unknown
    /// runtime: as reported.
    public static func reportedStop(positionTicks: Int64, runtimeTicks: Int64?, naturalEnd: Bool, video: Bool = true) -> ReportedStop {
        let position = max(0, positionTicks)
        let runtime = runtimeTicks.flatMap { $0 > 0 ? $0 : nil }
        if naturalEnd { return ReportedStop(positionTicks: 0, ended: true) }
        // Not video (audio, a book): the server records it by another rule.
        guard video else { return ReportedStop(positionTicks: position, ended: false) }
        // No runtime: Jellyfin assumes the video was played through.
        guard let runtime else { return ReportedStop(positionTicks: 0, ended: true) }
        guard position != 0 else { return ReportedStop(positionTicks: 0, ended: false) }
        if position * 100 < runtime * 5 { return ReportedStop(positionTicks: 0, ended: false) }
        if position * 100 > runtime * 90 || position >= runtime - ticksPerSecond { return ReportedStop(positionTicks: 0, ended: true) }
        if runtime < 300 * ticksPerSecond { return ReportedStop(positionTicks: 0, ended: true) }
        return ReportedStop(positionTicks: position, ended: false)
    }

    /// The user data a page shows: while the report is pending, the stop the player just reported; once it has landed
    /// (or with nothing reported), the server's answer as it is. Favorite and the rest are never touched.
    public static func displayedUserData(server: ItemUserData, reported: ReportedStop?, reportPending: Bool) -> ItemUserData {
        guard reportPending, let reported else { return server }
        var shown = server
        if reported.ended { shown.played = true; shown.playbackPositionTicks = 0 } else { shown.playbackPositionTicks = reported.positionTicks }
        shown.playedPercentage = nil
        return shown
    }

    /// A season page shows itself watched while a stop report is on its way when every episode it has (not missing)
    /// now shows watched. Seasons only; the server's answer replaces it when the report lands.
    public static func seasonShownWatched(season: MediaItem, episodes: [MediaItem], reportPending: Bool) -> MediaItem {
        let available = episodes.filter { !$0.isMissing }
        guard reportPending, season.type == "Season", !available.isEmpty, available.allSatisfy(\.userData.played),
              !season.userData.played else { return season }
        var shown = season
        shown.userData.played = true
        shown.userData.unplayedItemCount = 0
        return shown
    }
}
