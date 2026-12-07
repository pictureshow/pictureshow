// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension MediaItem {
    public var episodeCode: String? {
        guard (parentIndexNumber ?? 0) < 1900, (indexNumber ?? 0) < 10_000 else { return nil }
        let season = parentIndexNumber.map { $0 == 0 ? "Special" : "S\($0)" }
        return [season, indexNumber.map { "E\($0)" }].compactMap { $0 }.joined(separator: " ").nilIfEmpty
    }

    public var airDateLabel: String? {
        guard let date = premiereDate.map({ String($0.prefix(10)) }), date.count == 10,
              LiveRules.instant(date + "T00:00:00Z") != nil else { return nil }
        let parts = date.split(separator: "-").compactMap { Int($0) }
        guard parts.count == 3, (1...12).contains(parts[1]) else { return nil }
        return "\(Self.months[parts[1] - 1]) \(parts[2]), \(parts[0])"
    }
    private static let months = ["Jan","Feb","Mar","Apr","May","Jun","Jul","Aug","Sep","Oct","Nov","Dec"]

    public var episodeMarker: String? { episodeCode ?? airDateLabel }

    public var cardCaption: String? {
        switch type {
        case "Episode": return [seriesName, episodeMarker, Catalog.runtimeLabel(runTimeTicks).nilIfEmpty].compactMap { $0 }.joined(separator: " · ")
        case "Series":
            guard let start = productionYear ?? premiereDate.flatMap({ Int($0.prefix(4)) }) else { return nil }
            if recordingStatus == "Continuing" { return "\(start) – present" }
            if recordingStatus == "Ended", let end = recordingEndDate.flatMap({ Int($0.prefix(4)) }), end > start { return "\(start) – \(end)" }
            return String(start)
        case "Movie","Video","MusicVideo","Trailer": return productionYear.map(String.init)
        default: return nil
        }
    }

    public enum CardBadge: Equatable { case watched, unplayed(String) }

    public var cardBadge: CardBadge? {
        if isEmptyContainer { return nil }
        if isWatched { return .watched }
        guard let count = userData.unplayedItemCount, count > 0 else { return nil }
        return .unplayed(count > 999 ? "999+" : String(count))
    }

    public func cardProgress(override: Double? = nil) -> Double? {
        guard !isEmptyContainer, override != nil || !isWatched else { return nil }
        let value = min(1, max(0, override ?? progress))
        return value > 0 ? value : nil
    }

    public func resumeFrame(preferredWidth: Int = 320) -> (source: String, tile: TrickplayTile, position: Int64)? {
        guard !isEmptyContainer, !isWatched, userData.playbackPositionTicks >= 10_000 else { return nil }
        let ms = userData.playbackPositionTicks / 10_000
        guard let source = trickplay[id] != nil ? id : (trickplay.count == 1 ? trickplay.keys.first : nil),
              let info = PlaybackExtras.chooseTrickplay(item: self, mediaSourceID: source, preferredWidth: preferredWidth),
              let tile = PlaybackExtras.trickplayTile(info, positionMs: ms) else { return nil }
        return (source, tile, ms)
    }
}
