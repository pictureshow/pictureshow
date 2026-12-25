// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

/// PLAY-01: which films play as they are, which the server only hands over in another container, and which it converts,
/// judged from the profile the way the server judges.
final class AppleVideoTests: XCTestCase {
    private enum Way: String { case direct, copied, converted }
    private struct Film {
        var container = "mkv", codec = "hevc", profile = "Main 10", level = 153, bits = 10, width = 3840, height = 2160, range = "HDR10", tag: String?
    }
    private static let hdr = AppleVideo(h264Level: 52, hevcLevel: 183, tenBit: true, hdr: true, dolbyVision: true)

    private func way(_ film: Film, on video: AppleVideo, converting: Bool = false) -> Way {
        let profile = AppleProfile.json(video: video, forceAVCTranscode: converting)
        func list(_ value: Any?) -> [String] { (value as? String ?? "").components(separatedBy: ",") }
        func holds(_ condition: [String: Any]) -> Bool {
            let wanted = condition["Value"] as! String, kind = condition["Condition"] as! String
            func compare(_ number: Int) -> Bool { kind == "LessThanEqual" ? number <= Int(wanted)! : number >= Int(wanted)! }
            switch condition["Property"] as! String {
            case "Width": return compare(film.width)
            case "Height": return compare(film.height)
            case "VideoLevel": return compare(film.level)
            case "VideoBitDepth": return compare(film.bits)
            case "VideoProfile": return wanted.components(separatedBy: "|").contains(film.profile.lowercased())
            case "VideoRangeType": return wanted.components(separatedBy: "|").contains(film.range)
            case "VideoCodecTag": return film.tag.map(wanted.components(separatedBy: "|").contains) ?? true
            default: XCTFail("unknown rule"); return false
            }
        }
        func fits(_ container: String) -> Bool {
            (profile["CodecProfiles"] as! [[String: Any]]).filter { rule in
                rule["Type"] as? String == "Video" && rule["Codec"] as? String == film.codec
                    && (rule["Container"] == nil || list(rule["Container"]).contains(container))
                    && (rule["ApplyConditions"] as? [[String: Any]] ?? []).allSatisfy(holds)
            }.allSatisfy { ($0["Conditions"] as! [[String: Any]]).allSatisfy(holds) }
        }
        let direct = (profile["DirectPlayProfiles"] as! [[String: Any]])[0]
        if list(direct["Container"]).contains(film.container), list(direct["VideoCodec"]).contains(film.codec), fits(film.container) { return .direct }
        return (profile["TranscodingProfiles"] as! [[String: Any]]).contains { list($0["VideoCodec"]).contains(film.codec) } && fits("mkv") ? .copied : .converted
    }

    func testAnHDRScreenGetsTheFilmItself() {
        for range in ["SDR", "HDR10", "HDR10Plus", "HLG", "DOVI", "DOVIWithHDR10", "DOVIWithHDR10Plus", "DOVIWithHLG", "DOVIInvalid"] {
            XCTAssertEqual(way(Film(range: range), on: Self.hdr), .copied, range)
            XCTAssertEqual(way(Film(container: "mp4", range: range, tag: "hvc1"), on: Self.hdr), .direct, range)
        }
        XCTAssertEqual(way(Film(container: "mp4", tag: "hev1"), on: Self.hdr), .copied)
        XCTAssertEqual(way(Film(codec: "h264", profile: "High", level: 40, bits: 8, width: 2048, height: 858, range: "SDR"), on: Self.hdr), .copied)
        XCTAssertEqual(way(Film(container: "mp4", codec: "h264", profile: "High", level: 51, bits: 8, range: "SDR"), on: Self.hdr), .direct)
    }

    func testWhatTheDeviceCannotShowIsConverted() {
        var plain = Self.hdr
        plain.hdr = false; plain.dolbyVision = false
        for range in ["HDR10", "HLG", "DOVI", "DOVIWithHDR10"] { XCTAssertEqual(way(Film(range: range), on: plain), .converted, range) }
        XCTAssertEqual(way(Film(range: "SDR"), on: plain), .copied)
        // Any second kind on the list makes the server copy Dolby Vision to a screen that can't show it.
        XCTAssertEqual(plain.ranges, ["SDR"])
        var noDolby = Self.hdr
        noDolby.dolbyVision = false
        XCTAssertEqual(way(Film(range: "DOVI"), on: noDolby), .converted)
        XCTAssertEqual(way(Film(range: "DOVIWithHDR10"), on: noDolby), .copied)
        XCTAssertEqual(way(Film(level: 186, width: 7680, height: 4320), on: Self.hdr), .converted)
        XCTAssertEqual(way(Film(range: "SDR"), on: AppleVideo()), .converted)
        XCTAssertEqual(way(Film(range: "SDR"), on: Self.hdr, converting: true), .converted)
    }

    func testAV1IsHandedOverOnlyToADeviceThatDecodesIt() {
        var able = Self.hdr
        able.av1Level = 13
        let film = Film(codec: "av1", profile: "Main", level: 8, bits: 8, width: 1920, height: 1080, range: "SDR")
        XCTAssertEqual(way(film, on: able), .copied)
        XCTAssertEqual(way(film, on: Self.hdr), .converted)
        XCTAssertEqual(way(film, on: able, converting: true), .converted)
    }

    func testAnUprightPhoneVideoIsA1080pPicture() {
        let small = AppleVideo(h264Level: 42)
        func clip(_ width: Int, _ height: Int) -> Way { way(Film(container: "mp4", codec: "h264", profile: "High", level: 52, bits: 8, width: width, height: height, range: "SDR"), on: small) }
        for (width, height) in [(1080, 1920), (720, 1280), (576, 1246), (1920, 1080)] { XCTAssertEqual(clip(width, height), .direct) }
        for (width, height) in [(3840, 2160), (1920, 1440), (1080, 2400), (1440, 2560)] { XCTAssertEqual(clip(width, height), .converted) }
    }

    func testTheDeviceIsAskedNotItsName() {
        XCTAssertEqual(AppleVideo(hevc: true, av1: true, hdr: true) { _ in true }, AppleVideo(h264Level: 52, hevcLevel: 183, tenBit: true, cameraColor: true, hdr: true, dolbyVision: true, av1Level: 16))
        XCTAssertEqual(AppleVideo(hevc: true, hdr: true) { $0 == "hvc1.1.6.L123.B0" }, AppleVideo(h264Level: 42, hevcLevel: 123))
        XCTAssertEqual(AppleVideo(hevc: false, hdr: true) { _ in true }, AppleVideo(h264Level: 52))
    }
}
