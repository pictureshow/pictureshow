// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// PLAY-31. Read the series in descending DatePlayed order, scoped to the viewer.
/// Stream indices are local to a source. Only intent crosses episode boundaries.
public enum TrackCarry {
    public struct Choice: Equatable, Sendable {
        public let audioIndex: Int?
        public let subtitleIndex: Int?
        /// A recomputed server default must not be reported as a viewer selection.
        public let subtitleComputed: Bool
        public var changes: Bool { audioIndex != nil || subtitleIndex != nil }
    }

    public struct SubtitleRules: Codable, Sendable {
        public let mode: String
        public let language: String
        public init(mode: String, language: String) {
            self.mode = mode
            self.language = language
        }
    }

    public static func sources(recent: [MediaItem], targetID: String) -> [MediaItem] {
        recent.filter { !($0.userData.lastPlayedDate ?? "").trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }
            .prefix { $0.id != targetID }.filter { !$0.mediaSources.isEmpty }
    }

    private struct Intent: Hashable {
        let language: String?
        let forced: Bool
        let sdh: Bool
        init(_ stream: MediaStream) {
            language = PlaybackSelection.language(stream.language)
            let roles = PlaybackTrackLabels.roles(stream)
            forced = stream.type == "Subtitle" && roles.forced
            sdh = stream.type == "Subtitle" && roles.hearingImpaired
        }
    }

    /// nil verdict continues the walk. A decision with nil index stops it and keeps the default.
    private struct Decision {
        let index: Int?
        var agreed = false
    }

    public static func choose(sources: [MediaSource], target: MediaSource, targetAudio: Int, targetSubtitle: Int,
                              rememberAudio: Bool, rememberSubtitles: Bool, subtitleRules: SubtitleRules? = nil) -> Choice {
        let audio = rememberAudio ? sources.lazy.compactMap { audioDecision($0, target, targetAudio) }.first?.index : nil
        let language = target.audioLanguage(audio ?? targetAudio)
        let changed = audio != nil && language != target.audioLanguage(targetAudio)
        var baseline = targetSubtitle
        if changed, let subtitleRules {
            baseline = serverSubtitle(target, rules: subtitleRules, audioLanguage: language)
        }
        let decision = rememberSubtitles ? sources.lazy.compactMap {
            subtitleDecision($0, target, baseline, language, stale: changed && subtitleRules == nil)
        }.first : nil
        let replaced = baseline != targetSubtitle && (baseline >= 0 || targetSubtitle >= 0)
        return Choice(audioIndex: audio, subtitleIndex: decision?.index ?? (replaced ? baseline : nil),
                      subtitleComputed: replaced && decision?.index == nil && decision?.agreed != true)
    }

    private static func audioDecision(_ source: MediaSource, _ target: MediaSource, _ index: Int) -> Decision? {
        guard let picked = source.track("Audio", source.defaultAudioStreamIndex) else { return nil }
        let tracks = source.mediaStreams.filter { $0.type == "Audio" }
        let wanted = Intent(picked)
        let current = target.track("Audio", index)
        if current.map(Intent.init) == wanted, let channels = picked.channels, let previous = current?.channels,
           (channels > 2) != (previous > 2),
           tracks.contains(where: { Intent($0) == wanted && $0.channels.map { $0 > 2 } == (previous > 2) }),
           let layout = match(source, picked, target, where: { $0.channels.map { $0 > 2 } == (channels > 2) }) {
            return Decision(index: layout)
        }
        let offered = Set(tracks.map(Intent.init))
        guard offered.count > 1 else { return nil }
        if let current {
            if Intent(current) == wanted { return Decision(index: nil, agreed: true) }
            if !offered.contains(Intent(current)) { return nil }
        }
        return Decision(index: wanted.language == nil ? nil : match(source, picked, target))
    }

    private static func subtitleDecision(_ source: MediaSource, _ target: MediaSource, _ baseline: Int,
                                         _ language: String?, stale: Bool) -> Decision? {
        guard let index = source.defaultSubtitleStreamIndex,
              source.audioLanguage(source.defaultAudioStreamIndex) == language else { return nil }
        let tracks = source.mediaStreams.filter { $0.type == "Subtitle" }
        if index < 0 {
            guard !tracks.isEmpty else { return nil }
            return Decision(index: baseline < 0 ? nil : -1, agreed: baseline < 0)
        }
        guard let picked = source.track("Subtitle", index) else { return nil }
        let wanted = Intent(picked)
        var rejectedRole = false
        if baseline >= 0, let current = target.track("Subtitle", baseline).map(Intent.init) {
            if current == wanted { return Decision(index: nil, agreed: true) }
            let offered = tracks.contains { Intent($0) == current }
            if !stale && !offered { return nil }
            rejectedRole = offered && current.language == wanted.language
        }
        guard wanted.language != nil else { return Decision(index: nil) }
        return Decision(index: match(source, picked, target) ?? (rejectedRole ? -1 : nil))
    }

    private static func match(_ source: MediaSource, _ picked: MediaStream, _ target: MediaSource,
                              where accepts: (MediaStream) -> Bool = { _ in true }) -> Int? {
        let position = source.mediaStreams.filter { $0.type == picked.type }.firstIndex(of: picked)
        func same(_ a: String?, _ b: String?) -> Bool {
            guard let a, !a.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return false }
            return a.lowercased() == b?.lowercased()
        }
        func rank(_ offset: Int, _ candidate: MediaStream) -> [Int] {
            let layout = picked.type == "Audio" ? candidate.channels == picked.channels : candidate.isExternal == picked.isExternal
            return [same(candidate.title, picked.title) ? 0 : 1, same(candidate.codec, picked.codec) ? 0 : 1,
                    layout ? 0 : 1, offset == position ? 0 : 1, candidate.index]
        }
        let wanted = Intent(picked)
        let candidates = target.mediaStreams.filter { $0.type == picked.type }.enumerated()
            .filter { accepts($0.element) && Intent($0.element) == wanted }
        return candidates.min { rank($0.offset, $0.element).lexicographicallyPrecedes(rank($1.offset, $1.element)) }?.element.index
    }

    private static func serverSubtitle(_ target: MediaSource, rules: SubtitleRules, audioLanguage: String?) -> Int {
        if rules.mode == "None" { return -1 }
        let preferred = PlaybackSelection.language(rules.language)
        func matches(_ s: MediaStream) -> Bool { preferred == nil || PlaybackSelection.language(s.language) == preferred }
        func undefined(_ s: MediaStream) -> Bool {
            ["", "und", "unknown", "undetermined", "mul", "zxx"].contains(s.language?.lowercased() ?? "")
        }
        func priority(_ s: MediaStream) -> [Int] {
            [s.isExternal, s.isDefault, !s.isForced && matches(s), s.isForced && matches(s),
             s.isForced && undefined(s), s.isForced].map { $0 ? 0 : 1 }
        }
        let sorted = target.mediaStreams.filter { $0.type == "Subtitle" }
            .sorted { priority($0).lexicographicallyPrecedes(priority($1)) }
        func forced() -> MediaStream? {
            let candidates = sorted.filter { $0.isForced && (matches($0) || undefined($0)) }
            return candidates.first { matches($0) && undefined($0) } ?? candidates.first(where: matches) ?? candidates.first
        }
        let pick: MediaStream?
        switch rules.mode {
        case "Smart": pick = preferred == nil || audioLanguage != preferred ? sorted.first(where: matches) : forced()
        case "Always": pick = sorted.first { !$0.isForced && matches($0) } ?? forced()
        case "OnlyForced": pick = forced()
        default: pick = sorted.first { $0.isExternal || $0.isDefault || $0.isForced }
        }
        return pick?.index ?? -1
    }
}

private extension MediaSource {
    func track(_ type: String, _ index: Int?) -> MediaStream? {
        mediaStreams.first { $0.type == type && $0.index == index }
    }
    func audioLanguage(_ index: Int?) -> String? {
        PlaybackSelection.language(track("Audio", index)?.language)
    }
}
