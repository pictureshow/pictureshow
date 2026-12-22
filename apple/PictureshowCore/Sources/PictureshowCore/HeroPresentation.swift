// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct HeroImage: Encodable, Equatable, Sendable {
    public let itemId: String
    public let type: String
    public let tag: String

    init?(_ itemID: String?, _ type: String, _ tag: String?) {
        guard let itemID, !itemID.isEmpty, let tag, !tag.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return nil }
        self.itemId = itemID
        self.type = type
        self.tag = tag
    }
}

public struct HeroFacts: Sendable {
    public let episodeCode: String?
    public let year: Int?
    public let runtime: String?
    public let officialRating: String?
    public let communityRating: Double?
    public let endsAtEpochMillis: Int64?
}

extension MediaItem {
    public var heroBackdrop: HeroImage? {
        guard !withholdsContainerArt else { return nil }
        return HeroImage(id, "Backdrop", backdropImageTags.first)
            ?? HeroImage(parentBackdropItemId, "Backdrop", parentBackdropImageTags.first)
            ?? HeroImage(id, "Thumb", imageTags["Thumb"])
            ?? HeroImage(parentThumbItemId, "Thumb", parentThumbImageTag)
            ?? (type == "Episode" ? HeroImage(id, "Primary", imageTags["Primary"]) : nil)
    }

    public var heroLogo: HeroImage? {
        guard !withholdsContainerArt else { return nil }
        return HeroImage(id, "Logo", imageTags["Logo"]) ?? HeroImage(parentLogoItemId, "Logo", parentLogoImageTag)
    }

    public var withholdsContainerArt: Bool {
        ["CollectionFolder", "UserView", "Folder", "Playlist", "Genre", "MusicGenre", "Studio"].contains(type)
            || (type == "BoxSet" && lockData != false) || collectionType?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
    }

    public func heroFacts(nowMillis: Int64) -> HeroFacts {
        let duration = runTimeTicks.flatMap { (1...864_000_000_000).contains($0) ? $0 : nil }
        let year = productionYear ?? premiereDate.flatMap { Int($0.prefix(4)) }
        let playable = ["Movie", "Episode", "Video", "MusicVideo"].contains(type) && !isMissing
        let end = playable ? duration.map { nowMillis + ($0 - min($0, max(0, userData.playbackPositionTicks))) / 10_000 } : nil
        return HeroFacts(episodeCode: type == "Episode" && indexNumber != nil ? episodeCode : nil, year: year,
                         runtime: Catalog.runtimeLabel(duration).nilIfEmpty, officialRating: officialRating.flatMap {
                             $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty ? nil : $0
                         }, communityRating: communityRating.flatMap { $0.isFinite && $0 > 0 ? $0 : nil }, endsAtEpochMillis: end)
    }

    public var heroSummary: String? {
        guard let overview else { return nil }
        let lines = overview.replacingOccurrences(of: #"(?<=[.!?])\s+"#, with: "\n", options: .regularExpression)
            .components(separatedBy: .newlines).filter {
                $0.range(of: #"(?i)\b(?:https?://|www\.)\S+"#, options: .regularExpression) == nil
            }
        // An importer's ids ("vid:v12044gd0000…", a hash) are left out as on the next-up card (core summaryWithoutLinks).
        return PlaybackExtras.nextCardOverview(lines.joined(separator: " ").split(whereSeparator: { $0.isWhitespace }).joined(separator: " "))
    }

    public var homeSummary: String? {
        var seen = Set<String>()
        return heroSummary ?? genres.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }
            .filter { !$0.isEmpty && seen.insert($0).inserted }.prefix(3).joined(separator: " · ").nilIfEmpty
    }

    public func showsHomeFacts(_ facts: HeroFacts) -> Bool {
        facts.officialRating == nil || facts.episodeCode != nil || facts.year != nil || facts.runtime != nil ||
            facts.communityRating != nil || facts.endsAtEpochMillis != nil || homeSummary != nil
    }
}

extension MediaItem {
    public func cardImage(wide: Bool) -> HeroImage? {
        guard !withholdsContainerArt else { return nil }
        let primary = HeroImage(id, "Primary", imageTags["Primary"])
        let thumb = HeroImage(id, "Thumb", imageTags["Thumb"])
        let backdrop = HeroImage(id, "Backdrop", backdropImageTags.first)
            ?? HeroImage(parentBackdropItemId, "Backdrop", parentBackdropImageTags.first)
        if wide || type == "Episode" {
            let own = thumb ?? (type == "Episode" ? primary : nil)
            return own ?? backdrop ?? HeroImage(parentThumbItemId, "Thumb", parentThumbImageTag) ?? primary
        }
        let album = albumId?.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty == false
            ? HeroImage(albumId, "Primary", albumPrimaryImageTag) : nil
        return primary ?? album ?? HeroImage(seriesId, "Primary", seriesPrimaryImageTag) ?? backdrop ?? thumb
    }
}
