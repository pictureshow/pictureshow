// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation

public struct CastQueueProjection: Equatable, Sendable {
    public let order: [String]
    public let item, next, previous: String?
    public let repeatMode: String
    public let reason: String?
}

public struct CastTrackReload: Equatable, Sendable {
    public let allowed: Bool
    public let ticks: Int64
    public let paused: Bool
    public var action: String { allowed ? "renegotiate-and-load" : "unavailable" }
}

extension CastPolicies {
    /// The receiver may reorder occurrences but cannot supply new media identities.
    public static func queue(entries: [String], media: [String], current: String?,
                             receiverOrder: [String] = [], repeatMode: String = "off") -> CastQueueProjection {
        let mode = ["off", "one", "all"].contains(repeatMode) ? repeatMode : "off"
        let local = Set(entries), remote = Set(receiverOrder)
        let valid = entries.count == media.count && local.count == entries.count
        let known = remote.count == receiverOrder.count && remote.isSubset(of: local)
        let order = valid && known && !receiverOrder.isEmpty ? receiverOrder : entries
        let item = valid ? entries.firstIndex(where: { $0 == current }).map { media[$0] } : nil
        var next: String?, previous: String?
        if let i = order.firstIndex(where: { $0 == current }) {
            next = i + 1 < order.count ? order[i + 1] : (mode == "all" ? order.first : nil)
            previous = i > 0 ? order[i - 1] : nil
        }
        let reason = !valid ? "invalid-record" : !known ? "foreign-queue" : item == nil ? "unknown-entry" : nil
        return CastQueueProjection(order: order, item: item, next: next, previous: previous, repeatMode: mode, reason: reason)
    }

    public static func trackReload(ticks: Int64, paused: Bool, available: Bool, durationTicks: Int64? = nil) -> CastTrackReload {
        let end = durationTicks.flatMap { $0 > 0 ? $0 : nil } ?? Int64.max
        return CastTrackReload(allowed: available, ticks: min(end, max(0, ticks)), paused: paused)
    }
}
