// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class PlaybackPolicyEdgeTests: XCTestCase {
    func testViewingOverrideDoesNotLeakAcrossAutomaticQualityChoices() throws {
        let tuning = PlaybackTuning(raw: #"{"remoteBitrateMbps":null,"meteredBitrateMbps":80,"downmix":true,"maxAudioChannels":3}"#)
        XCTAssertEqual(tuning.bitrate(homeMbps: 20, network: .remote), 200_000_000)
        XCTAssertEqual(tuning.bitrate(homeMbps: 20, network: .metered, estimate: 12_500_000), 10_000_000)
        XCTAssertNil(tuning.maxAudioChannels)
        XCTAssertTrue(tuning.downmix)
        var quality = PlaybackQuality(overrideMbps: 80, estimatedBandwidth: 5_000_000)
        XCTAssertThrowsError(try quality.choose(70))
        XCTAssertEqual(quality.overrideMbps, 80)
        XCTAssertEqual(quality.estimatedBandwidth, 5_000_000)
        try quality.choose(nil)
        XCTAssertNil(quality.overrideMbps)
        XCTAssertNil(quality.estimatedBandwidth)
    }

    func testTVSettingsReflectOptionalSeerrAndCustomRates() throws {
        let page = PlaybackSettingsPage(television: true, homeMbps: 80, tuning: PlaybackTuning(["remoteBitrateMbps": 10]),
                                        seerrUser: "")
        let section = try XCTUnwrap(page.section(containing: "settings:syncplay"))
        XCTAssertEqual(section.rows.map(\.id), ["settings:syncplay", "settings:seerr", "settings:supporter", "settings:about"])
        let network = page.rows.first { $0.id == "settings:advanced:Network quality" }
        XCTAssertEqual(network?.supporting, "Home 80 Mbps · Away 10 Mbps · Metered 4 Mbps")
    }

    func testTransportAndTimingBoundaries() {
        XCTAssertEqual(SubtitleTiming.step(.max, by: -1), 9_900)
        XCTAssertEqual(SubtitleTiming.heldStep(-275, by: 1, heldMs: 2_000), 0)
        XCTAssertEqual(SubtitleTiming.heldStep(275, by: -1, heldMs: 2_000), 0)
        XCTAssertEqual(SubtitleTiming.heldStep(-1_000, by: -1, heldMs: 2_000), -1_500)
        XCTAssertFalse(SubtitleTiming.canStep(.min, by: -1))
        XCTAssertEqual(PlaybackInformation.reason("VideoBitrateNotSupported", qualityMbps: 80),
                       "Quality is capped at 80 Mbps in Settings. The server lowers the bitrate.")
    }

    func testDuplicateVideoCodecCannotEstablishAMeasuredRate() throws {
        let data = Data(#"{"Bitrate":500000,"MediaStreams":[{"Type":"Video","BitRate":200000}]}"#.utf8)
        let source = try JSONDecoder().decode(MediaSource.self, from: data)
        XCTAssertEqual(PlaybackQuality.streamBitrate(method: "DirectPlay", url: "", source: source), 500_000)
        XCTAssertNil(PlaybackQuality.streamBitrate(method: "Transcode", url: "?VideoCodec=copy&VideoCodec=copy", source: source))
    }
}
