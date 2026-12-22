// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// PLAY-65: what a viewer picked for one title before playing it. The tracks are kept with a description of themselves,
/// because a server renumbers streams when a file is replaced or a subtitle is added, and an old number would then
/// quietly play something else.
public struct PlayChoice: Codable, Equatable, Sendable {
    public let source: String
    public let audio: Int?
    /// -1 is Off, a real choice; nil leaves it to the usual rules.
    public let subtitle: Int?
    public let audioTrack, subtitleTrack: String?
}

public enum PlayChoices {
    /// Something to choose: a second version, a second language or commentary, or any subtitles at all.
    public static func offered(_ sources: [MediaSource]) -> Bool {
        sources.count > 1 || sources.contains { $0.tracks("Audio").count > 1 || !$0.tracks("Subtitle").isEmpty }
    }

    /// What plays when nothing was picked: the player's own rule for a freshly opened source.
    public static func usual(_ source: MediaSource, preferredLanguage: String) -> PlayChoice {
        of(source,
           audio: PlaybackSelection.defaultStream(streams: source.mediaStreams, type: "Audio", serverIndex: source.defaultAudioStreamIndex, preferredLanguage: preferredLanguage),
           subtitle: PlaybackSelection.defaultStream(streams: source.mediaStreams, type: "Subtitle", serverIndex: source.defaultSubtitleStreamIndex, preferredLanguage: preferredLanguage))
    }

    public static func of(_ source: MediaSource, audio: Int?, subtitle: Int?) -> PlayChoice {
        PlayChoice(source: source.id ?? "", audio: audio.flatMap { $0 >= 0 ? $0 : nil }, subtitle: subtitle,
                   audioTrack: source.tracks("Audio").first { $0.index == audio }?.signature,
                   subtitleTrack: source.tracks("Subtitle").first { $0.index == subtitle }?.signature)
    }

    /// `saved` against the files the title has now. Nil once its version is gone. A track found under another number
    /// keeps the choice; one that is gone goes back to the usual rule for that kind of track only.
    public static func resolve(_ saved: PlayChoice, _ sources: [MediaSource]) -> PlayChoice? {
        guard let source = sources.first(where: { $0.id == saved.source }) else { return nil }
        let subtitle = saved.subtitle == -1 ? -1 : find(source.tracks("Subtitle"), saved.subtitle, saved.subtitleTrack)
        return of(source, audio: find(source.tracks("Audio"), saved.audio, saved.audioTrack), subtitle: subtitle)
    }

    /// The same tracks on another version: the very same one if it's there, else one in the same language, else that
    /// version's usual. Off stays off.
    public static func onVersion(_ current: PlayChoice, from: MediaSource, to: MediaSource, preferredLanguage: String) -> PlayChoice {
        let usual = usual(to, preferredLanguage: preferredLanguage)
        func carried(_ type: String, _ index: Int?, _ signature: String?) -> Int? {
            let language = from.tracks(type).first { $0.index == index }?.language.flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0.lowercased() }
            let tracks = to.tracks(type)
            return tracks.first { $0.signature == signature }?.index
                ?? language.flatMap { wanted in tracks.first { $0.language?.lowercased() == wanted }?.index }
        }
        return of(to, audio: carried("Audio", current.audio, current.audioTrack) ?? usual.audio,
                  subtitle: current.subtitle == -1 ? -1 : (carried("Subtitle", current.subtitle, current.subtitleTrack) ?? usual.subtitle))
    }

    /// Where the chosen version starts. A server that keeps a place for each version has the last word once this one has
    /// been watched after the title itself; until then the film carries on from where the title was left.
    public static func position(title: ItemUserData, version: ItemUserData) -> Int64 {
        let newer = version.lastPlayedDate.map { $0 >= (title.lastPlayedDate ?? "") } ?? false
        return newer || version.playbackPositionTicks > 0 ? version.playbackPositionTicks : title.playbackPositionTicks
    }

    /// "4K · English · Subtitles off". A part that says nothing (no subtitles to turn off, a language nobody named) is left out.
    public static func line(_ choice: PlayChoice, _ sources: [MediaSource], languageName: (String?) -> String?) -> String {
        guard let source = sources.first(where: { $0.id == choice.source }) else { return "" }
        let subtitles = source.tracks("Subtitle")
        let spoken = source.tracks("Audio").first { $0.index == choice.audio }.flatMap { track -> String? in
            let name = languageName(track.language)
            guard [track.title, track.displayTitle].compactMap({ $0 }).contains(where: { $0.lowercased().contains("commentary") }) else { return name }
            let words = [name, "commentary"].compactMap { $0 }.joined(separator: " ")
            return words.prefix(1).uppercased() + words.dropFirst()
        }
        var words: String?
        if !subtitles.isEmpty {
            words = "Subtitles off"
            if let shown = subtitles.first(where: { $0.index == choice.subtitle }) {
                words = languageName(shown.language).map { $0 + " subtitles" } ?? "Subtitles on"
            }
        }
        return [versionName(source, sources), spoken, words].compactMap { $0 }.joined(separator: " · ")
    }

    /// "4K", "1080p". Two versions of the same size go by the names the server gives them.
    public static func versionName(_ source: MediaSource, _ sources: [MediaSource]) -> String? {
        let own = size(source)
        if let own, sources.filter({ size($0) == own }).count <= 1 { return own }
        return source.name.flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0 } ?? own
    }

    private static func size(_ source: MediaSource) -> String? {
        guard let video = source.tracks("Video").first else { return nil }
        // A cropped or upright picture loses one side and keeps the other, so either names it.
        let long = max(video.width ?? 0, video.height ?? 0), short = min(video.width ?? 0, video.height ?? 0)
        if long == 0 { return nil }
        if long >= 3200 || short >= 2000 { return "4K" }
        if long >= 2200 || short >= 1300 { return "1440p" }
        if long >= 1700 || short >= 1000 { return "1080p" }
        return long >= 1100 || short >= 700 ? "720p" : "SD"
    }

    private static func find(_ tracks: [MediaStream], _ index: Int?, _ signature: String?) -> Int? {
        guard let index, let signature else { return nil }
        let same = tracks.filter { $0.signature == signature }
        return (same.first { $0.index == index } ?? (same.count == 1 ? same.first : nil))?.index
    }
}

private extension MediaSource {
    func tracks(_ type: String) -> [MediaStream] { mediaStreams.filter { $0.type == type } }
}

private extension MediaStream {
    var signature: String {
        [(language ?? "").lowercased(), title ?? "", (codec ?? "").lowercased(), String(channels ?? 0),
         String(isForced), String(isHearingImpaired), String(isExternal)].joined(separator: "|")
    }
}
