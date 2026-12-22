// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class HomeReachTests: XCTestCase {
    func testBackoffStartsQuicklyAndStaysAtThirtySeconds() {
        XCTAssertEqual([-1, 0, 1, 2, 3, 4, 5, Int.max].map(homeReachRetryMillis),
                       [3000, 3000, 5000, 10000, 20000, 30000, 30000, 30000])
    }
}
