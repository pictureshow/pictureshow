// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum PlaybackNetwork: String, Sendable {
    case home = "Home", remote = "Remote", metered = "Metered"

    public static func classify(metered: Bool, localEndpoint: Bool) -> Self {
        metered ? .metered : (localEndpoint ? .home : .remote)
    }
    public static func uniqueLocalAddress(_ bytes: [UInt8]) -> Bool {
        bytes.count == 16 && bytes[0] & 0xfe == 0xfc
    }
    public static func shouldReduce(currentCap: Int, proposedCap: Int, sampleCount: Int, sampleBytes: Int, elapsedMs: Int) -> Bool {
        proposedCap > 0 && proposedCap < currentCap && sampleCount >= 2 && sampleBytes >= 131_072 && elapsedMs >= 30_000
    }
    private static let lowBufferMs = 5_000
    public static func fallingBehind(aheadMs: Int, gainMs: Int, elapsedMs: Int, speed: Float) -> Bool {
        aheadMs < lowBufferMs && elapsedMs > 0 && gainMs >= 0 && Float(gainMs) < Float(elapsedMs) * max(0.1, speed)
    }
    public static func sustained(shortageMs: Int) -> Bool { shortageMs >= 10_000 }
    public static func shortageStart(previousSample: Int, previousAhead: Int, now: Int) -> Int {
        previousAhead < lowBufferMs && (0...lowBufferMs).contains(now &- previousSample) ? previousSample : now
    }

    public func automaticContext(configuredBitrate: Int) -> String {
        let prefix = "Up to \(PlaybackQuality.bitrate(configuredBitrate))"
        switch self {
        case .home: return prefix + " on your home network"
        case .remote: return prefix + " away from home"
        case .metered: return prefix + " on mobile data or a metered hotspot"
        }
    }
}

public struct ActiveReadBandwidth {
    public struct Sample: Encodable {
        public let bitrate, bytes: Int
    }
    private var bytes = 0, nanos = 0
    public init() {}
    public mutating func reset() { bytes = 0; nanos = 0 }
    public mutating func record(bytes count: Int, nanos elapsed: Int, network: Bool, fullSpeed: Bool) -> Sample? {
        guard network && fullSpeed else { reset(); return nil }
        guard count > 0 && elapsed >= 0 else { return nil }
        bytes += count
        nanos += elapsed
        guard bytes >= 131_072 && nanos >= 1_000_000_000 else { return nil }
        defer { reset() }
        let bits = Double(bytes) * 8_000_000_000 / Double(nanos)
        return Sample(bitrate: bits >= Double(Int.max) ? Int.max : max(1, Int(bits)), bytes: bytes)
    }
}

public struct PlaybackQuality: Sendable {
    public static let rates = [120, 80, 40, 20, 10, 4]
    public static var choices: [Int?] { [nil] + rates.map(Optional.some) }
    public private(set) var overrideMbps: Int?
    public private(set) var estimatedBandwidth: Int?
    public init(overrideMbps: Int? = nil, estimatedBandwidth: Int? = nil) {
        self.overrideMbps = overrideMbps
        self.estimatedBandwidth = estimatedBandwidth
    }
    public mutating func choose(_ mbps: Int?) throws {
        guard Self.choices.contains(mbps) else { throw CocoaError(.coderInvalidValue) }
        overrideMbps = mbps
        estimatedBandwidth = nil
    }
    public static func choiceLabel(_ mbps: Int?) -> String { mbps.map { "\($0) Mbps" } ?? "Auto" }
    static func bitrate(_ bits: Int) -> String {
        if bits < 1_000 { return "<1 kbps" }
        return bits % 1_000_000 == 0 ? "\(bits / 1_000_000) Mbps" : "\(bits / 1_000) kbps"
    }
    public static func cap(ceiling: Int, estimate: Int) -> Int {
        guard estimate > 0 && estimate < ceiling else { return ceiling }
        let budget = estimate / 5 * 4
        let rung = rates.first { $0 * 1_000_000 <= budget } ?? 4
        return min(ceiling, rung * 1_000_000)
    }
    public func notice(active: Int, configured: Int, stream: Int?) -> String? {
        guard overrideMbps == nil, active < configured, let stream, stream > 0, active < stream else { return nil }
        return "Lowered to \(Self.bitrate(active)) because the connection slowed. Choose Quality → Auto to try again."
    }
    public static func adjustment(ceiling: Int, estimate: Int, stream: Int?) -> (cap: Int, reroute: Bool, notice: String?) {
        let cap = cap(ceiling: ceiling, estimate: estimate)
        let reroute = cap < ceiling && cap < (stream ?? 0) && estimate > 0 && estimate / 5 * 4 < (stream ?? 0)
        return (cap, reroute, reroute ? Self().notice(active: cap, configured: ceiling, stream: stream) : nil)
    }
    /// A transcode URL only states limits. In a remux even the original total may include omitted audio tracks.
    public static func streamBitrate(method: String, url: String, total: Int?, video: Int?) -> Int? {
        if method != "Transcode" { return total.flatMap { $0 > 0 ? $0 : nil } }
        let values = URLComponents(string: url)?.queryItems?.filter { $0.name.lowercased() == "videocodec" } ?? []
        guard values.count == 1, values[0].value?.lowercased() == "copy", let video, video > 0 else { return nil }
        return video
    }
}
