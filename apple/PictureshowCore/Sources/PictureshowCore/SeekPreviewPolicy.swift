// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// Jellyfin trickplay options, regeneration progress and time estimates.
public enum SeekPreviewPolicy {
    public enum Mode: String, Codable, Sendable {
        case off = "Off", keyframes = "Keyframes", exact = "Exact"
    }
    public struct Grid: Codable, Equatable, Sendable {
        public let tileWidth, tileHeight: Int
        public init(tileWidth: Int, tileHeight: Int) {
            self.tileWidth = tileWidth
            self.tileHeight = tileHeight
        }
        static let standard = Grid(tileWidth: 10, tileHeight: 10)
        static let upgrade = Grid(tileWidth: 8, tileHeight: 8)
    }
    public struct Library: Codable, Sendable {
        public let collectionType: String?
        public let enabled: Bool
        public init(collectionType: String?, enabled: Bool) {
            self.collectionType = collectionType
            self.enabled = enabled
        }
    }
    public static func isVideoLibrary(_ collectionType: String?) -> Bool {
        guard let type = collectionType, !type.allSatisfy(\.isWhitespace) else { return true }
        return ["movies", "tvshows", "homevideos", "musicvideos", "mixed"].contains(type.lowercased())
    }
    public struct Options: Codable, Sendable {
        public let keyframeOnly: Bool?
        public let grid: Grid
        public let intervalMs: Int
        public init(keyframeOnly: Bool?, grid: Grid, intervalMs: Int) {
            self.keyframeOnly = keyframeOnly
            self.grid = grid
            self.intervalMs = intervalMs
        }
        public func mode(libraries: [Library]) -> Mode {
            guard libraries.contains(where: { $0.enabled && isVideoLibrary($0.collectionType) }) else { return .off }
            return keyframeOnly == true ? .keyframes : .exact
        }
        /// A grid change makes Jellyfin regenerate existing previews on the next nightly pass.
        public func options(for target: Mode, current: Mode) -> Self {
            switch (target, current) {
            case (.off, _), (.exact, .exact): return self
            case (.exact, .keyframes):
                return Self(keyframeOnly: false, grid: grid == .standard ? .upgrade : .standard, intervalMs: intervalMs)
            default:
                return Self(keyframeOnly: keyframeOnly.map { _ in target == .keyframes }, grid: grid, intervalMs: intervalMs)
            }
        }
    }
    public struct Item: Codable, Sendable {
        public let runTimeTicks: Int64?
        public let videoType: String?
        public let grids: [Grid]
        public init(runTimeTicks: Int64?, videoType: String?, grids: [Grid]) {
            self.runTimeTicks = runTimeTicks
            self.videoType = videoType
            self.grids = grids
        }
        public func eligible(intervalMs: Int) -> Bool {
            guard let ticks = runTimeTicks, ticks > 0, ticks / 10_000 >= Int64(intervalMs) else { return false }
            return !["iso", "dvd", "bluray"].contains(videoType?.lowercased() ?? "")
        }
    }
    public struct Progress: Codable, Sendable {
        public let eligible, made, exact: Int
        public func done(mode: Mode) -> Int { mode == .exact ? exact : made }
    }
    public static func progress(items: [Item], options: Options, mode: Mode) -> Progress {
        let items = items.filter { $0.eligible(intervalMs: options.intervalMs) }
        return Progress(eligible: items.count, made: items.filter { !$0.grids.isEmpty }.count,
                        exact: mode == .exact ? items.filter { $0.grids.contains(options.grid) }.count : 0)
    }
    public static func percent(done: Int, total: Int) -> Int? {
        total <= 0 ? nil : min(total, max(0, done)) * 100 / total
    }
    public struct Snapshot: Codable, Sendable {
        public let epochMs, done: Int
        public init(epochMs: Int, done: Int) {
            self.epochMs = epochMs
            self.done = done
        }
        public func kept(stored: Self?, storedMode: Mode?, mode: Mode) -> Self {
            guard let stored, storedMode == mode, done >= stored.done, epochMs - stored.epochMs <= 14 * 86_400_000 else { return self }
            return stored
        }
        public func daysLeft(earlier: Self?, remaining: Int) -> Int? {
            guard remaining > 0 else { return 0 }
            guard let earlier, done > earlier.done else { return nil }
            let days = Double(epochMs - earlier.epochMs) / 86_400_000
            guard days >= 0.75 else { return nil }
            return Int(min(Double(Int32.max), ceil(Double(remaining) / (Double(done - earlier.done) / days))))
        }
    }
}
