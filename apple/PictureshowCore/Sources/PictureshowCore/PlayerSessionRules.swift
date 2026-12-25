// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Belongs to the viewing session so that a timed choice survives an episode change.
public struct PlayerSleepTimer: Sendable {
    public enum Choice: String, Sendable {
        // Not shown: stored sleep timer choice names.
        case off = "Off", end = "EndOfEpisode", thirty = "Minutes30", sixty = "Minutes60", ninety = "Minutes90"
        public var minutes: Int? {
            switch self {
            case .off, .end: return nil
            case .thirty: return 30
            case .sixty: return 60
            case .ninety: return 90
            }
        }
        public func label(movie: Bool) -> String {
            if self == .end { return movie ? tr("End of movie") : tr("End of episode") }
            return minutes.map { trn($0, "{n} minute", "{n} minutes") } ?? trIn("sleep timer", "Off")
        }
    }
    public private(set) var choice = Choice.off
    public private(set) var asleep = false
    private var start = 0
    private var heldItem: String?
    public init() {}
    public mutating func choose(_ next: Choice, nowMs: Int) {
        choice = next
        start = nowMs
    }
    public mutating func wake() { asleep = false }
    public func remaining(nowMs: Int) -> Int? { choice.minutes.map { max(0, start + $0 * 60_000 - nowMs) } }
    @discardableResult public mutating func tick(nowMs: Int, item: String, ended: Bool) -> Bool {
        guard remaining(nowMs: nowMs) == 0 || (choice == .end && ended) else { return false }
        choice = .off
        start = 0
        asleep = true
        heldItem = item
        return true
    }
    public func allowsAutomaticNext(item: String) -> Bool { !asleep && choice != .end && heldItem != item }
    public func caption(nowMs: Int, movie: Bool = false) -> String? {
        if choice == .end { return movie ? tr("Sleep after this movie") : tr("Sleep after this episode") }
        return remaining(nowMs: nowMs).map {
            // For translators: the sleep timer pauses playback in {n} minutes. A short note beside the clock.
            tr("Sleep {n} min", ["n": max(1, ($0 + 59_999) / 60_000)])
        }
    }
}

public struct DialogueCompressor: Sendable {
    public static let dialogue = Self(threshold: -26, ratio: 2, knee: 8, makeupDb: 3)
    public static let night = Self(threshold: -34, ratio: 4, knee: 10, makeupDb: 12)
    public static let ceilingDbtp = -1.5
    private let threshold, ratio, knee: Double
    public let makeupDb: Double
    public static func availability(encodedAudio: Bool, engineSupports: Bool) -> String {
        // Not shown: internal policy states for vectors.
        engineSupports ? (encodedAudio ? "Passthrough" : "Applies") : "Unsupported"
    }
    public func gainDb(_ level: Double) -> Double {
        let over = level - threshold, half = knee / 2, slope = 1 / ratio - 1
        if over <= -half { return 0 }
        if over >= half { return slope * over }
        return slope * (over + half) * (over + half) / (2 * knee)
    }
}

public struct PlaybackEnginePolicy: Sendable {
    public enum Engine { case platform, mpv }
    // Not shown: internal policy action names.
    public enum FirstFrameAction: String { case wait = "Wait", withoutPassthrough = "WithoutPassthrough", platform = "Platform" }
    private let eligible, explicit: Bool
    public init(preferMpv: Bool, available: Bool, live: Bool, offline: Bool, syncPlay: Bool, audio: Bool, failed: Bool = false) {
        eligible = available && !live && !offline && !syncPlay && !audio && !failed
        explicit = preferMpv
    }
    private static let solvable: Set<String> = [
        "containernotsupported", "videocodecnotsupported", "audiocodecnotsupported", "subtitlecodecnotsupported",
        "audioisexternal", "secondaryaudionotsupported", "audiochannelsnotsupported", "audioprofilenotsupported",
        "audiosampleratenotsupported", "audiobitdepthnotsupported", "audiobitratenotsupported",
        "videocodectagnotsupported", "anamorphicvideonotsupported", "unknownaudiostreaminfo"
    ]
    public var first: Engine { eligible && explicit ? .mpv : .platform }
    public func retryWithMpv(method: String, reasons: [String]) -> Bool {
        eligible && !explicit && method == "Transcode" && !reasons.isEmpty && reasons.allSatisfy { Self.solvable.contains($0.lowercased()) }
    }
    public func choose(method: String, reasons: [String], mpvMethod: String?) -> (engine: Engine, askedMpv: Bool) {
        if first == .mpv { return (.mpv, true) }
        guard retryWithMpv(method: method, reasons: reasons) else { return (.platform, false) }
        return (mpvMethod != nil && mpvMethod != "Transcode" ? .mpv : .platform, true)
    }
    public static func firstFrame(loaded: Bool, firstFrame: Bool, dataReadyForMs: Int?, loadedForMs: Int, passthrough: Bool) -> FirstFrameAction {
        guard loaded && !firstFrame && ((dataReadyForMs ?? 0) >= 8_000 || loadedForMs >= 20_000) else { return .wait }
        return passthrough ? .withoutPassthrough : .platform
    }
}
