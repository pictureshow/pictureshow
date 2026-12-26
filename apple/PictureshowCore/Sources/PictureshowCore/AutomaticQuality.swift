// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

extension PlaybackNetwork {
    /// PLAY-26: walking from mobile data to Wi-Fi, or back, leaves a file that plays as it is alone when its known rate fits the
    /// new network's limit: asking again would only stop the picture for the same answer. Anything else is asked for again, so
    /// a limit for mobile data always holds and a conversion can become the original.
    public static func keepsStream(original: Bool, streamBitrate: Int?, cap: Int) -> Bool {
        guard original, let streamBitrate, streamBitrate > 0 else { return false }
        return streamBitrate <= cap
    }

    /// Less film than this says little about a stream's rate: a quiet scene, one odd piece.
    private static let measuredMediaMs = 5_000

    /// What a stream weighs, from the bytes that brought so much film; nil while too little of it came.
    public static func measuredBitrate(bytes: Int, mediaMs: Int) -> Int? {
        guard bytes > 0, mediaMs >= measuredMediaMs else { return nil }
        return Int(min(Double(Int32.max), Double(bytes) * 8_000 / Double(mediaMs)))
    }
}

/// PLAY-26. Automatic quality goes down at most once in 30 seconds, and only while the player is short of film: under five
/// seconds ahead and filling slower than it plays, without a break for ten seconds. It never goes up within a viewing. The first
/// reading only sets where counting starts, and one too small to measure (a playlist) changes nothing. The 30 seconds start only
/// when the caller really applies the reduction; one the stream doesn't need keeps the shortage running.
public struct BandwidthGuard: Sendable {
    /// Less than this is a playlist or the first bytes of a piece, and says nothing about the line.
    public static let leastBytes = 131_072
    private var samples = 0
    private var changedAt: Int?
    private var before: (at: Int, end: Int, ahead: Int)?
    private var shortSince: Int?
    public init() {}

    /// Before the first picture: the line and the stream when what is ready took longer to come than it lasts, and at least ten
    /// seconds. A server that converts slowly sends in bursts, which the estimate shows.
    public static func slowStart(cap: Int, estimate: Int, stream: Int?, bytes: Int, readyMs: Int, tookMs: Int) -> (estimate: Int, stream: Int)? {
        guard bytes >= leastBytes, readyMs >= 2_000, tookMs >= 10_000, tookMs > readyMs else { return nil }
        let stream = stream ?? Int(min(Double(Int32.max), Double(bytes) * 8_000 / Double(readyMs)))
        return PlaybackQuality.adjustment(ceiling: cap, estimate: estimate, stream: stream).reroute ? (estimate, stream) : nil
    }

    /// A paused viewer or a stream that is opened again says nothing about the connection.
    public mutating func interrupt() { before = nil; samples = 0; shortSince = nil }

    public mutating func reduction(cap: Int, estimate: Int, bytes: Int, nowMs: Int, bufferedMs: Int, positionMs: Int, speed: Float = 1,
                                   applies: (Int) -> Bool = { _ in true }) -> Int? {
        guard bytes >= Self.leastBytes, estimate > 0 else { return nil }
        let baseline = before, ahead = bufferedMs - positionMs
        before = (nowMs, bufferedMs, ahead)
        let proposed = PlaybackQuality.cap(ceiling: cap, estimate: estimate)
        guard let baseline, PlaybackNetwork.fallingBehind(aheadMs: ahead, gainMs: bufferedMs - baseline.end, elapsedMs: nowMs - baseline.at, speed: speed),
              estimate < cap, proposed < cap else { samples = 0; shortSince = nil; return nil }
        samples += 1
        let since = shortSince ?? PlaybackNetwork.shortageStart(previousSample: baseline.at, previousAhead: baseline.ahead, now: nowMs)
        shortSince = since
        guard PlaybackNetwork.sustained(shortageMs: nowMs - since),
              PlaybackNetwork.shouldReduce(currentCap: cap, proposedCap: proposed, sampleCount: samples, sampleBytes: bytes, elapsedMs: changedAt.map { nowMs - $0 } ?? Int.max),
              applies(estimate) else { return nil }
        samples = 0; shortSince = nil; changedAt = nowMs
        return estimate
    }
}

/// What the line carries. AVPlayer's own reading is a long average: half a minute after a line became slow it still says what
/// the line was, and the quality would be lowered to something that is still too much. So it is held against the most that came
/// in any one look of the last ten seconds. A server that converts slowly sends its pieces in bursts, and those show the line.
public struct LineReading: Sendable {
    private var last: (at: Int, bytes: Int)?
    private var looks: [(at: Int, rate: Int)] = []
    private static let windowMs = 10_000
    public init() {}

    public mutating func look(bytes: Int, nowMs: Int) {
        if let last, bytes >= last.bytes, nowMs > last.at { looks.append((nowMs, Int(min(Double(Int32.max), Double(bytes - last.bytes) * 8_000 / Double(nowMs - last.at))))) }
        last = (nowMs, bytes)
        looks.removeAll { nowMs - $0.at > Self.windowMs }
    }

    public func estimate(player: Int) -> Int {
        guard let most = looks.map(\.rate).max(), most > 0 else { return player }
        return player > 0 ? min(player, most) : most
    }
}

/// What a converted stream weighs, from its pieces as they arrive (PLAY-26). The first piece only sets where counting starts.
public struct ConvertedStreamRate: Sendable {
    private var stream: Int?
    private var from: Int?
    private var lastEnd = 0, bytes = 0, lastPosition = 0, lastAt = 0
    /// The position and the time are read a moment apart.
    private static let slackMs = 2_000
    public init() {}

    public mutating func reset() { from = nil }

    public mutating func sample(stream: Int, bytes arrived: Int, bufferedMs: Int, positionMs: Int, nowMs: Int, speed: Float = 1) -> Int? {
        // The clock went back, or further than playing takes it: film that was skipped never arrived.
        let moved = positionMs - lastPosition
        let skipped = moved < -Self.slackMs || Double(moved) > Double(nowMs - lastAt) * Double(speed) + Double(Self.slackMs)
        if stream != self.stream || bufferedMs < lastEnd || skipped { from = nil }
        self.stream = stream
        lastEnd = bufferedMs; lastPosition = positionMs; lastAt = nowMs
        guard let from else { from = bufferedMs; bytes = 0; return nil }
        bytes += arrived
        return PlaybackNetwork.measuredBitrate(bytes: bytes, mediaMs: bufferedMs - from)
    }
}
