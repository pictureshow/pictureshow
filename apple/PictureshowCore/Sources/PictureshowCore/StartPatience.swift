// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

/// PLAY-02: how long an original gets to show its first picture, asked once a second.
/// Three clocks run one at a time: silence stops the start after 45 s in a row; slow data or an unopened index converts
/// after 45 s in all; enough data with no picture converts after 10 s.
public struct StartPatience: Sendable {
    public enum Next: String, Equatable, Sendable {
        case wait = "Wait"
        case convert = "Convert"
        case stop = "Stop"
    }

    public static let silentSeconds = 45
    public static let slowSeconds = 45
    public static let stuckSeconds = 10

    private let neededBitsPerSecond: Int64?, stuckSeconds: Int
    private var silent = 0
    private var slow = 0
    private var stuck = 0

    public init(neededBitsPerSecond: Int64?, stuckSeconds: Int = StartPatience.stuckSeconds) {
        self.neededBitsPerSecond = neededBitsPerSecond
        self.stuckSeconds = stuckSeconds
    }

    /// The first byte came: silence resets.
    public mutating func heard() { silent = 0 }

    /// One second gone by without a picture.
    public mutating func second(answered: Bool, opened: Bool, taking: Bool, bytes: Int64?) -> Next {
        let needed = neededBitsPerSecond.flatMap { $0 > 0 ? $0 : nil }
        if !answered {
            silent += 1
        } else {
            silent = 0
            let short = taking && bytes != nil && needed != nil && bytes! * 8 < needed!
            if !opened || short { slow += 1 } else { stuck += 1 }
        }
        if silent >= Self.silentSeconds { return .stop }
        if slow >= Self.slowSeconds || stuck >= stuckSeconds { return .convert }
        return .wait
    }
}
