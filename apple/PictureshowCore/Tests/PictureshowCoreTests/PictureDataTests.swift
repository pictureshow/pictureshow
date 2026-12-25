// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class PictureDataTests: XCTestCase {
    /// OBSERVED on Jellyfin 12: the right size and the right end, and one block in the middle not written yet.
    func testAPictureWithAnUnwrittenBlockIsntWhole() {
        let head: [UInt8] = [0xff, 0xd8, 0xff, 0xe0] + Array(repeating: 1, count: 300) + [0xff, 0xda]
        var bytes = head + Array(repeating: UInt8(7), count: 20_000 - head.count - 2) + [0xff, 0xd9]
        XCTAssertTrue(PictureData.whole(Data(bytes)))
        bytes.replaceSubrange(8192..<12_288, with: Array(repeating: 0, count: 4096))
        XCTAssertFalse(PictureData.whole(Data(bytes)))

        // Zeros in a color profile, before the picture begins, are its own.
        var profile: [UInt8] = [0xff, 0xd8, 0xff, 0xe2] + Array(repeating: 0, count: 9_000) + [0xff, 0xda]
        profile += Array(repeating: 7, count: 5_000) + [0xff, 0xd9]
        XCTAssertTrue(PictureData.whole(Data(profile)))
    }
}
