// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

enum QualityCueVectors {
    /// Replay the same wall-clock events as TouchPlayerQualityContextRegressionTest.
    /// The reset and sheet cases continue a preceding change in that test.
    static func run(_ i: [String: Any], profile: String?) throws -> [String: Any] {
        func number(_ key: String) throws -> Int { try XCTUnwrap(i[key] as? Int) }
        var requests: [Int?] = []
        let start = i["bandwidthA"] as? Int ?? 6_000_000
        var host = ViewingQuality(quality: PlaybackQuality(estimatedBandwidth: start), ceiling: 120_000_000,
                                  stream: 180_000_000) { requests.append($0) }
        var now: Int64 = 0
        func advance(_ key: String) throws {
            now += Int64(try number(key))
            host.tick(nowMs: now)
        }
        func changed(_ key: String) throws {
            host.bandwidth(try number(key), nowMs: now)
            try advance("settleMs")
        }
        var visible: Bool { host.cue.visible != nil }
        XCTAssertNotNil(host.cue.fact)
        switch profile {
        case "quality-cue-lifecycle":
            try advance("mountSettleMs")
            let initial = visible
            try changed("bandwidthB")
            let polite = host.cue.liveRegion == "polite"
            XCTAssertTrue(visible)
            try advance("visibleCheckMs")
            let changedVisible = visible
            try advance("expiryAdvanceMs")
            let expired = visible
            try changed("bandwidthB")
            let replay = visible
            host.changeSpace(nowMs: now) { $0.controlsVisible = false }
            try advance("controlsSettleMs")
            host.changeSpace(nowMs: now) { $0.controlsVisible = true }
            try advance("controlsSettleMs")
            return ["initialVisible": initial, "changedVisible": changedVisible, "polite": polite, "expiredVisible": expired,
                    "equalReplay": replay, "controlsRevealReplay": visible, "requestCount": requests.count]
        case "quality-cue-reset":
            let prior = try number("restoreBandwidth")
            host.bandwidth(prior, nowMs: now)
            now += 6_000
            host.tick(nowMs: now)
            host.bandwidth(i["clearBandwidth"] as? Int, nowMs: now)
            try advance("settleMs")
            let noFact = host.cue.fact == nil, cleared = visible
            try changed("restoreBandwidth")
            return ["nullFact": noFact, "nullVisible": cleared, "newEpisodeVisible": visible]
        case "quality-cue-priority" where i["sheet"] != nil:
            host.bandwidth(18_000_000, nowMs: now)
            now += 6_000
            host.changeSpace(nowMs: now) { $0.sheet = i["sheet"] as? String }
            try advance("sheetSettleMs")
            let sheet = host.cue.space.sheet != nil
            try changed("pendingBandwidth")
            try advance("holdMs")
            let blocked = visible
            host.changeSpace(nowMs: now) { $0.sheet = nil }
            try advance("sheetSettleMs")
            return ["sheetVisible": sheet, "blockedCueVisible": blocked, "resumedCueVisible": visible, "requestCount": requests.count]
        case "quality-cue-priority":
            host.conversion(nowMs: now)
            try advance("mountSettleMs")
            try changed("bandwidthB")
            try advance("blockedCheckMs")
            let before = host.cue.conversionVisible, blocked = visible
            try advance("blockingDurationMs")
            try advance("expiryMarginMs")
            let resumed = visible
            try advance("cueExpiryAdvanceMs")
            XCTAssertFalse(visible)
            return ["conversionVisibleBeforeExpiry": before, "blockedCueVisible": blocked,
                    "conversionVisibleAfterExpiry": host.cue.conversionVisible, "resumedCueVisible": resumed]
        default: throw ClientError.invalidResponse
        }
    }
}
