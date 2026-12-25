// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// SET-25: the nine groups of Settings, in order, under the same names on every screen. `inside` is what the list of
/// groups says is in each one.
public enum SettingsGroup: String, CaseIterable, Identifiable, Hashable, Sendable {
    case account, home, appearance, playback, subtitles, sound, downloads, devices, help
    public var id: Self { self }

    public var title: String {
        switch self {
        case .account: return tr("Account")
        case .home: return tr("Home")
        case .appearance: return tr("Appearance")
        case .playback: return tr("Playback")
        case .subtitles: return tr("Subtitles & languages")
        case .sound: return tr("Sound & picture")
        case .downloads: return tr("Downloads")
        case .devices: return tr("Devices & services")
        case .help: return tr("Help & about")
        }
    }

    /// Downloads shows on the screens that can keep them.
    public static func shown(downloads: Bool) -> [SettingsGroup] { allCases.filter { $0 != .downloads || downloads } }
}

/// SET-29: `days` drops a show nobody has watched for longer than that, nil keeps every show; `rewatches` also offers
/// the next episode of a show watched before and started again.
public struct NextUpRule: Codable, Equatable, Sendable {
    public static let dayChoices: [Int?] = [nil, 30, 90, 180, 365]
    public let days: Int?
    public let rewatches: Bool
    public init(days: Int? = nil, rewatches: Bool = false) { self.days = days; self.rewatches = rewatches }
    enum CodingKeys: String, CodingKey { case days, rewatches }
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(days: try c.decodeIfPresent(Int.self, forKey: .days), rewatches: try c.decodeIfPresent(Bool.self, forKey: .rewatches) ?? false)
    }
    /// "Never" is written down, so it takes the place of an earlier number.
    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(days, forKey: .days); try c.encode(rewatches, forKey: .rewatches)
    }

    /// What Jellyfin's Next up is asked for on top of the usual; nothing when both are as they always were.
    public func parameters(now: Date) -> [String: String] {
        var asked: [String: String] = [:]
        if let days, days > 0 { asked["nextUpDateCutoff"] = ISO8601DateFormatter().string(from: now.addingTimeInterval(-Double(days) * 86_400)) }
        if rewatches { asked["enableRewatching"] = "true" }
        return asked
    }
}

/// SET-25 to SET-27 and SET-34: the player's own choices, read one by one so a value from a newer app spoils only itself.
public struct PlayerChoices: Equatable, Sendable {
    public static let skips = [5, 10, 15, 20, 30, 45, 60]
    public static let controls = [3, 5, 10, 15, 20, 30]
    public let skipBackSeconds, skipForwardSeconds: Int
    /// Seconds the controls stay without a press; nil keeps the player's own timing.
    public let controlsSeconds: Int?
    /// What Left and Right do on a TV whose player is our own. Apple TV plays with the system's.
    public let arrows: String
    public let defaultSpeed: Double

    public init(_ fields: [String: Any] = [:]) {
        let f = PreferenceFields(fields: fields)
        skipBackSeconds = f.allowed("skipBackSeconds", Self.skips) ?? 10
        skipForwardSeconds = f.allowed("skipForwardSeconds", Self.skips) ?? 10
        controlsSeconds = f.allowed("controlsSeconds", Self.controls)
        // Not shown: stored preference values.
        arrows = f.choice("arrows", ["Skip", "ShowControls"])
        defaultSpeed = (fields["defaultSpeed"] as? NSNumber).map(\.doubleValue).flatMap { PlaybackSpeeds.choices.contains($0) ? $0 : nil } ?? 1
    }
    public init(raw: String) { self.init(PreferenceFields.parse(raw)) }

    /// SET-26: `automaticMs` is the player's own timing.
    public static func controlsTimeoutMs(seconds: Int?, automaticMs: Int64) -> Int64 {
        seconds.flatMap { controls.contains($0) ? Int64($0) * 1_000 : nil } ?? automaticMs
    }
}

/// SET-34: which videos the server converts even though this device could play them, and what it converts them to.
public struct ConversionChoices: Equatable, Sendable {
    public enum Videos: String, CaseIterable, Sendable {
        // Not shown: stored preference values.
        case whenNeeded = "WhenNeeded", fourK = "FourK", av1 = "Av1", fourKAndAv1 = "FourKAndAv1", everything = "Everything"
        public var skipsFourK: Bool { self == .fourK || self == .fourKAndAv1 }
        public var skipsAv1: Bool { self == .av1 || self == .fourKAndAv1 }
    }
    // Not shown: stored preference values.
    public enum Format: String, CaseIterable, Sendable { case automatic = "Automatic", h264 = "H264", hevc = "Hevc" }
    public let videos: Videos
    public let playOriginals: Bool
    public let format: Format
    public init(videos: Videos = .whenNeeded, playOriginals: Bool = true, format: Format = .automatic) {
        self.videos = videos; self.playOriginals = playOriginals; self.format = format
    }

    /// The three switches of a request for a title. It is about video, and never undoes a repair that needs the picture
    /// copied as it is.
    public func allows(audio: Bool, requireVideoStreamCopy: Bool) -> (directPlay: Bool, directStream: Bool, copyVideo: Bool) {
        let all = videos == .everything && !audio && !requireVideoStreamCopy
        return ((playOriginals || audio) && !all, !all, !all)
    }
}

/// CAT-38: what a viewer narrows results to. Collections stay under All.
public enum SearchType: String, CaseIterable, Sendable {
    // Not shown: search filter identifiers.
    case all = "All", movies = "Movies", shows = "Shows", episodes = "Episodes", people = "People", playlists = "Playlists", music = "Music"

    public func holds(_ kind: SearchKind) -> Bool {
        switch self {
        case .all: return true
        case .movies: return kind == .movies
        case .shows: return kind == .shows
        case .episodes: return kind == .episodes
        case .people: return kind == .people
        case .playlists: return kind == .playlists
        case .music: return kind.isMusic
        }
    }

    /// The types these results hold, after All; none when there is nothing to choose between.
    public static func among(_ kinds: [SearchKind]) -> [SearchType] {
        let held = allCases.dropFirst().filter { type in kinds.contains(where: type.holds) }
        return held.count > 1 ? [.all] + held : []
    }

    /// The rows of this type; one the results no longer hold (a newer query) shows everything again.
    public func narrowed(_ kinds: [SearchKind]) -> [SearchKind] {
        Self.among(kinds).contains(self) ? kinds.filter(holds) : kinds
    }
}

extension LibraryFilters {
    public enum WatchState: String, CaseIterable, Sendable { case unwatched, inProgress = "in-progress", watched }
    public var watchState: WatchState? { unwatched == true ? .unwatched : inProgress == true ? .inProgress : watched == true ? .watched : nil }

    /// BROWSE-10: watched or not is one choice; picking one takes the other away.
    public func with(_ state: WatchState?) -> LibraryFilters {
        var next = self
        next.unwatched = state == .unwatched ? true : nil
        next.inProgress = state == .inProgress ? true : nil
        next.watched = state == .watched ? true : nil
        return next
    }
}
