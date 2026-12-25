// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct DetailActionSlot: Sendable {
    public enum Presentation: String, Sendable { case primary, icon }
    public let target: String
    public let presentation: Presentation
}

public struct ResumeProgress: Sendable {
    public let fraction: Float
    public let remaining: String?
}

extension CatalogRules {
    public static func detailActionSlots(itemType: String, isMissing: Bool = false, hasProgress: Bool = false,
                                         playsAgain: Bool = false, playbackReturn: Bool = false, canDownload: Bool = false,
                                         canFindSubtitles: Bool = false, hasTrailer: Bool = false, pending: Bool = false,
                                         canShuffle: Bool = false) -> [DetailActionSlot] {
        let leaf = ["Movie", "Episode", "Video"].contains(itemType)
        guard leaf || ["Series", "Season"].contains(itemType) else { return [] }
        var slots = [DetailActionSlot(target: "primary", presentation: .primary)]
        func icon(_ target: String) { slots.append(DetailActionSlot(target: target, presentation: .icon)) }
        if !isMissing && !playsAgain && (hasProgress || playbackReturn) {
            icon("from-start")
        }
        icon("played")
        icon("favorite")
        if !isMissing && !pending {
            if canDownload { icon("download") }
            if canFindSubtitles && leaf { icon("subtitles") }
            if hasTrailer && ["Movie", "Series"].contains(itemType) { icon("trailer") }
            if canShuffle && itemType == "Series" { icon("shuffle") }
        }
        return slots
    }

    public static func detailCreditsChoices(_ people: [PersonCredit]) -> [String] {
        func names(_ type: String) -> [String] {
            var seen = Set<String>()
            return people.filter { $0.type?.lowercased() == type }.map { $0.name.trimmingCharacters(in: .whitespacesAndNewlines) }
                .filter { !$0.isEmpty && seen.insert($0).inserted }
        }
        func list(_ names: [String]) -> String {
            if names.count <= 2 { return listed(names) }
            return trn(
                names.count - 2,
                "{first}, {second} and {n} more",
                "{first}, {second} and {n} more",
                ["first": names[0], "second": names[1]]
            )
        }
        let directors = names("director"), writers = names("writer")
        let directed = directors.isEmpty ? nil : tr("Directed by {names}", ["names": list(directors)])
        let written = writers.isEmpty ? nil : tr("Written by {names}", ["names": list(writers)])
        if let directed, let written {
            let full = Set(directors) == Set(writers) ? tr("Written and directed by {names}", ["names": list(directors)]) : directed + " · " + written
            return [full, directed]
        }
        return [directed, written].compactMap { $0 }
    }

    public static func detailTagline(_ taglines: [String]) -> String? {
        taglines.lazy.map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.first { !$0.isEmpty }
    }

    private static func ticksLeft(_ item: MediaItem) -> Int64? {
        guard !item.isMissing, item.isResumable, let ticks = item.runTimeTicks, (1...864_000_000_000).contains(ticks) else { return nil }
        return max(0, ticks - item.userData.playbackPositionTicks)
    }

    /// "1h 51m left" of a started title; nil when it isn't started or its length isn't known.
    public static func timeLeft(_ item: MediaItem) -> String? {
        ticksLeft(item).map { ticks in
            let minutes = max(1, (ticks + 599_999_999) / 600_000_000)
            let hours = minutes / 60, remainder = minutes % 60
            // For translators: how much of a film or episode is still to play: "1h 53m left".
            return tr("{time} left", ["time": hoursMinutes(hours, remainder)])
        }
    }

    public static func resumeProgress(_ item: MediaItem) -> ResumeProgress? {
        guard item.isResumable, !item.isMissing else { return nil }
        let remaining = runtimeLabel(ticksLeft(item)).nilIfEmpty.map { tr("{time} left", ["time": $0]) }
        return ResumeProgress(fraction: Float(item.progress), remaining: remaining)
    }

    public static func detailPrimaryLabel(item: MediaItem, playItem: MediaItem?, finished: Bool = false) -> String {
        let base = detailPlayLabel(item: item, playItem: playItem, finished: finished)
        let playsAgain = finished && !["Series", "Season"].contains(item.type)
        guard !item.isMissing, !playsAgain, let playItem else { return base }
        let left = timeLeft(playItem)
        // A film's or an episode's own page: "Resume · 1h 53m left"; where it stopped when its length isn't known.
        guard ["Series", "Season"].contains(item.type) else { return left.map { tr("Resume") + " · " + $0 } ?? base }
        guard playItem.type == "Episode" else { return base }
        if item.type == "Season" {
            return [playItem.isResumable ? tr("Resume") : tr("Play"), left].compactMap { $0 }.joined(separator: " · ")
        }
        guard let left else { return base }
        return base.components(separatedBy: " · ")[0] + " · " + left
    }
}

public struct DetailMediaFacts: Sendable {
    public struct Summary: Sendable {
        public let label: String
        public let others: Int
        public let off: Bool
        public init(label: String, others: Int, off: Bool = false) {
            self.label = label; self.others = others; self.off = off
        }
        public var text: String { others > 0 ? "\(label) (+\(others))" : label }
    }

    public let badges: [String]
    /// The part that belongs in a title's facts line: resolution, and a range beyond the ordinary.
    public let picture: [String]
    public let audio, subtitle: Summary?
    public var spoken: String {
        var groups: [String] = []
        if !badges.isEmpty { groups.append(badges.joined(separator: ", ")) }
        if let audio {
            let track = tr("Audio: {track}", ["track": audio.label.replacingOccurrences(of: " · ", with: ", ")])
            groups.append(audio.others == 0 ? track : track + ", " + trn(audio.others, "{n} more audio track", "{n} more audio tracks"))
        }
        if let subtitle {
            if subtitle.off {
                groups.append(trn(subtitle.others, "Subtitles: off, {n} available", "Subtitles: off, {n} available"))
            } else {
                let track = tr("Subtitles: {track}", ["track": subtitle.label.replacingOccurrences(of: " · ", with: ", ")])
                groups.append(subtitle.others == 0 ? track : track + ", " + trn(subtitle.others, "{n} more subtitle", "{n} more subtitles"))
            }
        }
        return groups.joined(separator: ". ")
    }

    public init(source: MediaSource?, preferredLanguage: String, captionLanguage: String? = nil) {
        let streams = source?.mediaStreams ?? []
        let server = source?.defaultAudioStreamIndex
        let audioIndex = (server ?? 0) < 0
            ? TrackSelection.audioIndex(streams: streams, selected: nil, serverDefault: server)
            : PlaybackSelection.defaultStream(streams: streams, type: "Audio", serverIndex: server, preferredLanguage: preferredLanguage)
        let captionIndex = source.flatMap { source in
            captionLanguage.flatMap { Captions.index(source: source, preferredLanguage: $0) }
        }
        let subtitleIndex = captionIndex ?? PlaybackSelection.defaultStream(streams: streams, type: "Subtitle",
            serverIndex: source?.defaultSubtitleStreamIndex, preferredLanguage: preferredLanguage)
        self.init(source: source, audio: audioIndex, subtitle: subtitleIndex)
    }

    /// For tracks already chosen.
    public init(source: MediaSource?, audio audioIndex: Int, subtitle subtitleIndex: Int) {
        let streams = source?.mediaStreams ?? []
        let audios = streams.filter { $0.type == "Audio" }, subtitles = streams.filter { $0.type == "Subtitle" }
        let video = streams.first { $0.type == "Video" && !$0.isExternal }
        let selectedAudio = audios.first { $0.index == audioIndex }
        badges = [video?.detailResolution, video?.detailCodec, video?.detailRange, selectedAudio?.detailSpatial].compactMap { $0 }
        picture = [video?.detailResolution, video?.detailRange].compactMap { $0 }.filter { $0 != "SDR" }
        audio = Self.summary(audios, index: audioIndex)
        subtitle = Self.summary(subtitles, index: subtitleIndex) ?? (subtitles.isEmpty ? nil : Summary(label: trIn("subtitles", "Off"), others: subtitles.count, off: true))
    }

    private static func summary(_ tracks: [MediaStream], index: Int) -> Summary? {
        guard let pos = tracks.firstIndex(where: { $0.index == index }) else { return nil }
        var full = PlaybackTrackLabels.labels(tracks)[pos]
        if tracks.count > 1, tracks[pos].isDefault, tracks.filter(\.isDefault).count == 1 {
            let withDefault = PlaybackTrackLabels.label(tracks[pos], trackNumber: pos + 1, showDefault: true)
            let withoutDefault = PlaybackTrackLabels.label(tracks[pos], trackNumber: pos + 1, showDefault: false)
            if full.hasPrefix(withDefault) {
                full = withoutDefault + full.dropFirst(withDefault.count)
            }
        }
        let parts = full.components(separatedBy: " · ")
        let badges = Set([tr("Forced"), tr("SDH"), tr("External")])
        let trackParts = tr("Track {n}", ["n": "\n"]).components(separatedBy: "\n")
        func isNumbered(_ part: String) -> Bool {
            trackParts.count == 2 && part.hasPrefix(trackParts[0]) && part.hasSuffix(trackParts[1])
        }
        var kept: [String] = []
        for part in parts {
            if badges.contains(part) || isNumbered(part) || !kept.contains(where: { repeats(part, in: $0) }) {
                kept.append(part)
            }
        }
        return Summary(label: kept.joined(separator: " · "), others: tracks.count - 1)
    }

    /// Punctuation is insignificant, but only complete runs of words count as repetitions.
    private static func repeats(_ part: String, in label: String) -> Bool {
        let needle = part.lowercased().filter { $0.isLetter || $0.isNumber }
        if needle.isEmpty { return true }
        let words = label.lowercased().split { !$0.isLetter && !$0.isNumber }
        for start in words.indices {
            var rest = needle[...]
            for word in words[start...] {
                guard rest.hasPrefix(word) else { break }
                rest = rest.dropFirst(word.count)
                if rest.isEmpty { return true }
            }
        }
        return false
    }
}

private extension MediaStream {
    var detailResolution: String? {
        let w = width ?? 0, h = height ?? 0
        if w >= 6400 || h >= 4000 { return "8K" }
        if w >= 3200 || h >= 2000 { return "4K" }
        if w >= 1800 || h >= 1000 { return "1080p" }
        if w >= 1200 || h >= 700 { return "720p" }
        return w > 0 || h > 0 ? "SD" : nil
    }

    var detailCodec: String? {
        guard let value = codec?.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().nilIfEmpty else { return nil }
        switch value {
        case "hevc", "h265", "h.265": return "HEVC"
        case "h264", "avc", "h.264": return "H.264"
        case "mpeg2video", "mpeg2": return "MPEG-2"
        case "mpeg4": return "MPEG-4"
        case "vc1": return "VC-1"
        case "msmpeg4v3": return "DivX"
        default: return value.uppercased()
        }
    }

    var detailRange: String? { CatalogRules.dynamicRangeName(videoRangeType, transfer: colorTransfer) }
}

extension CatalogRules {
    /// The dynamic range from VideoRangeType. Dolby Vision outside Dolby's own rules (`DOVIInvalid`, profile 8.6 among it) is
    /// named by the picture under it, which its transfer tells; that and unknown values otherwise say nothing.
    static func dynamicRangeName(_ range: String?, transfer: String?) -> String? {
        switch range {
        case "DOVI", "DOVIWithHDR10", "DOVIWithHLG", "DOVIWithSDR", "DOVIWithEL", "DOVIWithHDR10Plus", "DOVIWithELHDR10Plus": return "Dolby Vision"
        case "HDR10Plus": return "HDR10+"
        case "HDR10", "HLG", "SDR": return range
        case "DOVIInvalid": return ["smpte2084": "HDR10", "arib-std-b67": "HLG"][transfer?.lowercased() ?? ""]
        default: return nil
        }
    }
}

private extension MediaStream {

    var detailSpatial: String? {
        switch audioSpatialFormat?.lowercased() {
        case "dolbyatmos": return "Atmos"
        case "dtsx": return "DTS:X"
        case nil:
            // Not shown: how the server names it.
            if profile?.lowercased().contains("dolby atmos") == true { return "Atmos" }
            if profile?.lowercased().contains("dts:x") == true { return "DTS:X" }
            return nil
        default: return nil
        }
    }
}
