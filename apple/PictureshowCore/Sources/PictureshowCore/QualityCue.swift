// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// One per playback host. A change becomes announced only when the screen
/// has a clear space to show it. Hiding controls must not replay an old cue.
public struct QualityCue: Sendable {
    public struct Space: Sendable {
        public var foreground = true
        public var controlsVisible = true
        public var preparing = false
        public var occupiedByCaptions = false
        public var occupiedByNotice = false
        public var measuredRoomAvailable = true
        public var sheet: String?
        public init() {}

        fileprivate var available: Bool {
            foreground && controlsVisible && !preparing && !occupiedByCaptions
                && !occupiedByNotice && measuredRoomAvailable && sheet == nil
        }
    }

    public private(set) var fact: String?
    public private(set) var visible: String?
    public private(set) var expiresAt: Int64?
    public var liveRegion: String? { visible == nil ? nil : "polite" }
    public var space = Space()
    private var announced: String?
    private var conversionStarted: Int64?
    public var conversionVisible: Bool { conversionStarted != nil }

    public init(initialFact: String?) {
        fact = initialFact
        announced = initialFact
    }

    public mutating func showConversion(nowMs: Int64) {
        conversionStarted = nowMs
        tick(nowMs: nowMs)
    }

    public mutating func dismissConversion(nowMs: Int64) {
        conversionStarted = nil
        tick(nowMs: nowMs)
    }

    public mutating func update(fact: String?, nowMs: Int64) {
        self.fact = fact
        if fact == nil { announced = nil }
        tick(nowMs: nowMs)
    }

    public mutating func tick(nowMs: Int64) {
        if let start = conversionStarted, nowMs &- start >= 10_000 { conversionStarted = nil }
        let allowed = space.available && !conversionVisible
        if !allowed || fact != visible || expiresAt.map({ nowMs >= $0 }) == true {
            visible = nil
            expiresAt = nil
        }
        if allowed, let fact, fact != announced {
            announced = fact
            visible = fact
            expiresAt = Ticks.adding(nowMs, 5_000)
        }
    }
}

/// Share the automatic reduction fact between the menu and transient announcement.
/// Only an explicit quality selection invokes the player's request handler.
public struct ViewingQuality {
    public private(set) var cue: QualityCue
    public private(set) var quality: PlaybackQuality
    public let ceiling: Int
    public var stream: Int?
    private let request: (Int?) -> Void

    public init(quality: PlaybackQuality, ceiling: Int, stream: Int?, request: @escaping (Int?) -> Void) {
        self.quality = quality
        self.ceiling = ceiling
        self.stream = stream
        self.request = request
        cue = QualityCue(initialFact: quality.reductionFact(ceiling: ceiling, stream: stream))
    }

    public mutating func bandwidth(_ estimate: Int?, nowMs: Int64) {
        quality = PlaybackQuality(overrideMbps: quality.overrideMbps, estimatedBandwidth: estimate)
        cue.update(fact: quality.reductionFact(ceiling: ceiling, stream: stream), nowMs: nowMs)
    }

    public mutating func choose(_ mbps: Int?, nowMs: Int64) throws {
        try quality.choose(mbps)
        cue.update(fact: nil, nowMs: nowMs)
        request(mbps)
    }

    public func detail(for choice: Int?, network: PlaybackNetwork) -> String? {
        guard choice == nil else { return nil }
        return [network.automaticContext(configuredBitrate: ceiling), cue.fact].compactMap { $0 }.joined(separator: "\n")
    }

    public mutating func changeSpace(nowMs: Int64, _ change: (inout QualityCue.Space) -> Void) {
        change(&cue.space)
        cue.tick(nowMs: nowMs)
    }

    public mutating func conversion(nowMs: Int64) { cue.showConversion(nowMs: nowMs) }
    public mutating func tick(nowMs: Int64) { cue.tick(nowMs: nowMs) }
}

extension PlaybackQuality {
    public func reductionFact(ceiling: Int, stream: Int?) -> String? {
        let cap = Self.cap(ceiling: ceiling, estimate: estimatedBandwidth ?? 0)
        return notice(active: cap, configured: ceiling, stream: stream)
    }
}
