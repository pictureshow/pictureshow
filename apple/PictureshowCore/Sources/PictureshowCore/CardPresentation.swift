// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension MediaItem {
    public var episodeCode: String? {
        guard (parentIndexNumber ?? 0) < 1900, (indexNumber ?? 0) < 10_000 else { return nil }
        let season = parentIndexNumber.map { $0 == 0 ? "Special" : "S\($0)" }
        return [season, indexNumber.map { "E\($0)" }].compactMap { $0 }.joined(separator: " ").nilIfEmpty
    }

    public var episodeMarker: String? { episodeCode ?? airDateLabel }

    public var cardCaption: String? {
        switch type {
        case "Episode": return [seriesName, episodeMarker, Catalog.runtimeLabel(runTimeTicks).nilIfEmpty].compactMap { $0 }.joined(separator: " · ")
        case "Series": return seriesYears
        case "Movie","Video","MusicVideo","Trailer": return productionYear.map(String.init)
        default: return nil
        }
    }

    public enum CardBadge: Equatable { case watched, unplayed(String), titles(String) }

    public var cardBadge: CardBadge? {
        if isEmptyContainer { return nil }
        if isWatched { return .watched }
        // The server's unplayed count for a collection counts every episode of the shows in it, which its page doesn't.
        if type == "BoxSet" { return childCount.flatMap { $0 > 0 ? .titles($0 > 999 ? "999+" : String($0)) : nil } }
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
