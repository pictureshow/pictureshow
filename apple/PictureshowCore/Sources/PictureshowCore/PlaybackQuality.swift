// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public enum PlaybackNetwork: String, Sendable {
    // Not shown: internal network names for vectors.
    case home = "Home", remote = "Remote", metered = "Metered"

    public static func classify(metered: Bool, localEndpoint: Bool) -> Self {
        metered ? .metered : (localEndpoint ? .home : .remote)
    }
    /// An address only the same network reaches: loopback, link-local, private and unique-local, as Android decides it.
    public static func localAddress(_ bytes: [UInt8]) -> Bool {
        if bytes.count == 4 {
            return bytes[0] == 10 || bytes[0] == 127 || (bytes[0] == 172 && (16...31).contains(bytes[1]))
                || (bytes[0] == 192 && bytes[1] == 168) || (bytes[0] == 169 && bytes[1] == 254)
        }
        guard bytes.count == 16 else { return false }
        if bytes.prefix(10).allSatisfy({ $0 == 0 }), bytes[10] == 255, bytes[11] == 255 { return localAddress(Array(bytes.suffix(4))) }
        if bytes.prefix(15).allSatisfy({ $0 == 0 }), bytes[15] == 1 { return true }
        // fe80::/10 and the older fec0::/10.
        return uniqueLocalAddress(bytes) || (bytes[0] == 0xfe && bytes[1] & 0x80 == 0x80)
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
        let rate = PlaybackQuality.bitrate(configuredBitrate)
        switch self {
        // For translators: {rate} is a speed: "Up to 20 Mbps on your home network".
        case .home: return tr("Up to {rate} on your home network", ["rate": rate])
        case .remote: return tr("Up to {rate} away from home", ["rate": rate])
        case .metered: return tr("Up to {rate} on mobile data or a metered hotspot", ["rate": rate])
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
    public static let choices = PlaybackPreferences.bitrates
    public static let rates = choices.compactMap { $0 }
    public private(set) var overrideMbps: Int?
    public private(set) var estimatedBandwidth: Int?
    public init(overrideMbps: Int? = nil, estimatedBandwidth: Int? = nil) {
        self.overrideMbps = overrideMbps
        self.estimatedBandwidth = estimatedBandwidth
    }
    public mutating func choose(_ mbps: Int?) throws {
        try PlaybackPreferences.validateBitrate(mbps)
        overrideMbps = mbps
        estimatedBandwidth = nil
    }
    // For translators: the video quality the app picks by itself.
    public static func choiceLabel(_ mbps: Int?) -> String { mbps.map { "\($0) Mbps" } ?? tr("Auto") }
    static func bitrate(_ bits: Int) -> String {
        if bits < 1_000 { return "<1 kbps" }
        return bits % 1_000_000 == 0 ? "\(bits / 1_000_000) Mbps" : "\(bits / 1_000) kbps"
    }
    public static func cap(ceiling: Int, estimate: Int) -> Int {
        guard estimate > 0 && estimate < ceiling else { return ceiling }
        let budget = estimate / 5 * 4
        let rung = rates.first { $0 * 1_000_000 <= budget } ?? rates.min() ?? 1
        return min(ceiling, rung * 1_000_000)
    }
    public func notice(active: Int, configured: Int, stream: Int?) -> String? {
        guard overrideMbps == nil, active < configured, let stream, stream > 0, active < stream else { return nil }
        return tr("Lowered to {rate} because the connection slowed. Choose Quality → Auto to try again.", ["rate": Self.bitrate(active)])
    }
    public static func adjustment(ceiling: Int, estimate: Int, stream: Int?) -> (cap: Int, reroute: Bool, notice: String?) {
        let cap = cap(ceiling: ceiling, estimate: estimate)
        let reroute = cap < ceiling && cap < (stream ?? 0) && estimate > 0 && estimate / 5 * 4 < (stream ?? 0)
        return (cap, reroute, reroute ? Self().notice(active: cap, configured: ceiling, stream: stream) : nil)
    }
    /// A transcode URL only states limits. In a remux even the original total may include omitted audio tracks.
    public static func streamBitrate(method: String, url: String, source: MediaSource) -> Int? {
        if method != "Transcode" { return source.bitrate.flatMap { $0 > 0 ? Int(exactly: $0) : nil } }
        guard PlaybackInformation.parameter("VideoCodec", url: url) == "copy",
              let rate = source.mediaStreams.first(where: { $0.type == "Video" })?.bitRate, rate > 0 else { return nil }
        return rate
    }
}
