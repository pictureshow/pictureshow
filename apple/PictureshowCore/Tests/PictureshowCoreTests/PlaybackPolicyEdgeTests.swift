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

    /// PLAY-26: the limit for mobile data is only lowered while the player is really short of film, for ten seconds on end.
    func testAutomaticQualityNeedsALastingShortage() {
        func run(_ guarded: inout BandwidthGuard, _ seconds: ClosedRange<Int>, ahead: Int = 4_000, gain: Int = 900) -> [Int] {
            seconds.filter { guarded.reduction(cap: 20_000_000, estimate: 4_000_000, bytes: 262_144, nowMs: $0 * 1_000, bufferedMs: 10_000 + ahead + $0 * gain, positionMs: 10_000 + $0 * 1_000) != nil }
        }
        var falling = BandwidthGuard(), healthy = BandwidthGuard(), paused = BandwidthGuard(), kept = BandwidthGuard()
        XCTAssertEqual(run(&falling, 0...30), [10], "once, and not again within thirty seconds")
        XCTAssertEqual(run(&healthy, 0...30, ahead: 20_000, gain: 700), [])
        XCTAssertEqual(run(&paused, 0...9), [])
        paused.interrupt()
        XCTAssertEqual(run(&paused, 10...19), [], "a pause starts it over")
        XCTAssertEqual(run(&kept, 0...9), [])
        XCTAssertNil(kept.reduction(cap: 20_000_000, estimate: 4_000_000, bytes: 262_144, nowMs: 10_000, bufferedMs: 23_000, positionMs: 20_000) { _ in false })
        XCTAssertNil(kept.reduction(cap: 20_000_000, estimate: 4_000_000, bytes: 2_048, nowMs: 10_500, bufferedMs: 23_400, positionMs: 20_500), "a playlist says nothing")
        XCTAssertEqual(run(&kept, 11...11), [11], "one the stream didn't need starts no wait")
    }

    /// PLAY-26: a line that became slow is read at what it is now, not at the player's long average. Pieces that come late but
    /// fast, from a server that converts slowly, say the line is fine.
    func testALineIsReadAtWhatItCarriesNow() {
        var line = LineReading(), bytes = 0
        XCTAssertEqual(line.estimate(player: 40_000_000), 40_000_000)
        for second in 0...30 { bytes += second < 10 ? 5_000_000 : 900_000; line.look(bytes: bytes, nowMs: second * 1_000) }
        XCTAssertEqual(line.estimate(player: 29_000_000), 7_200_000)
        XCTAssertEqual(line.estimate(player: 6_500_000), 6_500_000)
        for second in 31...60 { bytes += second % 8 == 0 ? 6_000_000 : 0; line.look(bytes: bytes, nowMs: second * 1_000) }
        XCTAssertEqual(line.estimate(player: 40_000_000), 40_000_000)
        XCTAssertEqual(line.estimate(player: 60_000_000), 48_000_000)
    }

    /// PLAY-26: a conversion's rate is what arrived over the film it brought. Film that was skipped never arrived.
    func testAConversionsRateStartsOverAfterASkip() {
        // Six seconds of film in fourteen is lowered before the first picture; the same film from a line that carries it isn't.
        XCTAssertEqual(BandwidthGuard.slowStart(cap: 20_000_000, estimate: 800_000, stream: nil, bytes: 1_300_000, readyMs: 6_000, tookMs: 14_000)?.estimate, 800_000)
        XCTAssertNil(BandwidthGuard.slowStart(cap: 20_000_000, estimate: 9_000_000, stream: nil, bytes: 1_300_000, readyMs: 6_000, tookMs: 14_000))
        XCTAssertNil(BandwidthGuard.slowStart(cap: 20_000_000, estimate: 800_000, stream: nil, bytes: 1_300_000, readyMs: 6_000, tookMs: 5_000))
        var rate = ConvertedStreamRate()
        func piece(_ second: Int, at position: Int, end: Int, stream: Int = 1) -> Int? {
            rate.sample(stream: stream, bytes: 10_800_000, bufferedMs: end * 1_000, positionMs: position * 1_000, nowMs: second * 1_000)
        }
        XCTAssertNil(piece(0, at: 0, end: 6), "the first only sets the start")
        XCTAssertEqual(piece(6, at: 6, end: 12), 14_400_000)
        XCTAssertEqual(piece(12, at: 12, end: 18), 14_400_000)
        XCTAssertNil(piece(14, at: 600, end: 606), "forward")
        XCTAssertEqual(piece(20, at: 606, end: 612), 14_400_000)
        XCTAssertNil(piece(21, at: 100, end: 106), "back")
        XCTAssertNil(piece(27, at: 106, end: 112, stream: 2), "another stream")
        XCTAssertEqual(piece(33, at: 112, end: 118, stream: 2), 14_400_000)
        rate.reset()
        XCTAssertNil(piece(39, at: 118, end: 124, stream: 2), "a pause")
    }

    func testOnlySilenceIsALostServer() {
        XCTAssertTrue(PlaybackReconnect.unansweredStream(NSError(domain: "AVFoundationErrorDomain", code: -11_800, userInfo: [NSUnderlyingErrorKey: URLError(.cannotConnectToHost) as NSError])))
        XCTAssertTrue(PlaybackReconnect.unansweredStream(NSError(domain: "CoreMediaErrorDomain", code: -12_889)), "a piece the server was too slow with")
        XCTAssertFalse(PlaybackReconnect.unansweredStream(NSError(domain: "CoreMediaErrorDomain", code: -12_881)))
        XCTAssertFalse(PlaybackReconnect.unansweredStream(URLError(.resourceUnavailable)))
        XCTAssertFalse(PlaybackReconnect.unansweredStream(NSError(domain: "AVFoundationErrorDomain", code: -11_828)))
        XCTAssertFalse(PlaybackReconnect.unansweredStream(nil))
        // What the player reports for a 500, a 502, a 503 and a playlist that never came (read from it on 2026-12-25).
        for (cause, silent) in [(-16_847, false), (-16_848, true), (-16_849, true), (-12_884, true)] {
            for domain in [NSOSStatusErrorDomain, "CoreMediaErrorDomain"] {
                XCTAssertEqual(PlaybackReconnect.unansweredStream(NSError(domain: NSURLErrorDomain, code: -1008, userInfo: [NSUnderlyingErrorKey: NSError(domain: domain, code: cause)])), silent)
            }
        }
        XCTAssertTrue(PlaybackReconnect.cutStream(NSError(domain: "AVFoundationErrorDomain", code: -11_800, userInfo: [NSUnderlyingErrorKey: URLError(.networkConnectionLost) as NSError])))
        XCTAssertFalse(PlaybackReconnect.cutStream(URLError(.timedOut)))
        XCTAssertFalse(PlaybackReconnect.cutStream(URLError(.cannotConnectToHost)))
        XCTAssertTrue(PlaybackReconnect.unanswered(ClientError.server(503)))
        XCTAssertFalse(PlaybackReconnect.unanswered(ClientError.server(500)))
    }

    func testDuplicateVideoCodecCannotEstablishAMeasuredRate() throws {
        let data = Data(#"{"Bitrate":500000,"MediaStreams":[{"Type":"Video","BitRate":200000}]}"#.utf8)
        let source = try JSONDecoder().decode(MediaSource.self, from: data)
        XCTAssertEqual(PlaybackQuality.streamBitrate(method: "DirectPlay", url: "", source: source), 500_000)
        XCTAssertNil(PlaybackQuality.streamBitrate(method: "Transcode", url: "?VideoCodec=copy&VideoCodec=copy", source: source))
    }
}
