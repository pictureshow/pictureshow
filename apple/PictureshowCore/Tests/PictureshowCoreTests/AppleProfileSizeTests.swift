// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

/// Which H.264 frame sizes the Apple profile lets play directly, judged the way the server does: every codec profile
/// for h264 whose ApplyConditions all hold must have all its Width/Height conditions hold.
final class AppleProfileSizeTests: XCTestCase {
    private func directPlays(_ width: Int, _ height: Int, _ profile: [String: Any] = AppleProfile.json(supportsHEVC: true)) -> Bool {
        let codecs = profile["CodecProfiles"] as! [[String: Any]]
        func holds(_ c: [String: Any]) -> Bool {
            let value: Int
            switch c["Property"] as! String { case "Width": value = width; case "Height": value = height; default: return true }
            let limit = Int(c["Value"] as! String)!
            switch c["Condition"] as! String {
            case "LessThanEqual": return value <= limit
            case "GreaterThanEqual": return value >= limit
            default: return true
            }
        }
        return codecs.filter { ($0["Codec"] as? String) == "h264" }.allSatisfy { p in
            let applies = ((p["ApplyConditions"] as? [[String: Any]]) ?? []).allSatisfy(holds)
            return !applies || (p["Conditions"] as! [[String: Any]]).allSatisfy(holds)
        }
    }

    func testUprightPhoneVideosPlayDirectly() {
        // Seen converting with VideoResolutionNotSupported before (TikTok saves, 2026-12-16).
        XCTAssertTrue(directPlays(1080, 1920))
        XCTAssertTrue(directPlays(720, 1280))
        XCTAssertTrue(directPlays(576, 1246))
    }

    func testLandscapeKeepsTheSame1080pLimit() {
        XCTAssertTrue(directPlays(1920, 1080))
        XCTAssertTrue(directPlays(1280, 720))
        XCTAssertFalse(directPlays(3840, 2160))
        XCTAssertFalse(directPlays(1920, 1440))
        XCTAssertFalse(directPlays(2560, 1080))
    }

    func testTallerThanUpright1080pStillConverts() {
        XCTAssertFalse(directPlays(1080, 2400))
        XCTAssertFalse(directPlays(1440, 2560))
    }
}
