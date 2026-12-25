// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class UnsentStopTests: XCTestCase {
    /// A place the server never took must win over its older one, and must never take back a newer viewing's.
    func testTheNewerViewingKeepsItsPlace() throws {
        let stopped = try XCTUnwrap(ISO8601DateFormatter().date(from: "2026-01-02T20:40:00Z"))
        let stop = UnsentStop(accountKey: "a", itemID: "film", sourceID: nil, reportedTicks: 24_000_000_000, placeTicks: 24_000_000_000, stoppedAt: stopped)
        func server(_ date: String?) throws -> ItemUserData {
            try JSONDecoder().decode(ItemUserData.self, from: JSONSerialization.data(withJSONObject: ["LastPlayedDate": date as Any? ?? NSNull(), "PlaybackPositionTicks": 0]))
        }
        XCTAssertTrue(stop.stands(over: try server("2026-01-02T20:00:00.1234567Z")), "the start of this same viewing")
        XCTAssertTrue(stop.stands(over: try server(nil)))
        XCTAssertFalse(stop.stands(over: try server("2026-01-02T21:15:00.1234567Z")), "watched on another device since")
        func watched(_ date: String) throws -> ItemUserData { var data = try server(date); data.played = true; return data }
        let old = "2026-01-01T09:00:00Z", began = "2026-01-02T20:00:00Z", later = "2026-01-02T21:15:00Z"
        for (before, date, stands, why) in [(false, old, false, "marked by hand elsewhere, which keeps the old date"),
                                            (false, began, true, "this viewing began since, and its place is the later one"),
                                            (true, old, true, "watched before and played again: it keeps the mark all along"),
                                            (true, later, false, "watched before, and watched or marked again since")] {
            let stop = UnsentStop(accountKey: "a", itemID: "film", sourceID: nil, reportedTicks: 9, placeTicks: 9, wasWatched: before, dateBefore: old, stoppedAt: stopped)
            XCTAssertEqual(stop.stands(over: try watched(date)), stands, why)
        }
        // Once this viewing's own start is known, its date is nobody else's news.
        func started(_ before: Bool, _ date: String) -> UnsentStop {
            UnsentStop(accountKey: "a", itemID: "film", sourceID: nil, reportedTicks: 9, placeTicks: 9, wasWatched: before, dateBefore: old, stoppedAt: stopped).knowing(date)
        }
        XCTAssertFalse(started(false, began).stands(over: try watched(began)), "marked elsewhere without a time, after this start")
        XCTAssertTrue(started(true, later).stands(over: try watched(later)), "a rewatch, on a server whose clock is ahead")
        XCTAssertFalse(started(true, began).stands(over: try watched(later)), "watched again elsewhere since")
        XCTAssertTrue(started(true, later).knowing(began).stands(over: try watched(later)), "an older answer that came late changes nothing")
    }
}
