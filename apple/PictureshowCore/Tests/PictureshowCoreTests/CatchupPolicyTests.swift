// SPDX-License-Identifier: MPL-2.0
import XCTest
@testable import PictureshowCore

final class CatchupPolicyTests: XCTestCase {
    func testPendingCastTraceEnvelopesRetainTheirStateAndSteps() throws {
        for suite in ["cast-capability", "cast-session", "cast-handoff", "cast-queue"] {
            XCTAssertNoThrow(try PendingSpecCaseManifest.validateEnvelope(["state": [:], "steps": [["event": [:], "expected": ["ok": true]]]], suite: suite))
            XCTAssertThrowsError(try PendingSpecCaseManifest.validateEnvelope(["input": [:], "expected": true], suite: suite))
            XCTAssertThrowsError(try PendingSpecCaseManifest.validateEnvelope(["state": [:], "steps": []], suite: suite))
            XCTAssertThrowsError(try PendingSpecCaseManifest.validateEnvelope(["state": [:], "steps": [["event": [:]]]], suite: suite))
        }
    }

    func testManifestRejectsUnknownIDsAndMismatchedContracts() throws {
        // Active and pending together are exactly the shared vectors; every active case still exists there.
        XCTAssertFalse(PendingSpecCaseManifest.vectorContracts.isEmpty)
        XCTAssertTrue(Set(SpecCaseManifest.contracts.keys).isSubset(of: Set(PendingSpecCaseManifest.vectorContracts.keys)))
        XCTAssertEqual(SpecCaseManifest.contracts.count + PendingSpecCaseManifest.contracts.count, PendingSpecCaseManifest.vectorContracts.count)
        XCTAssertEqual(PendingSpecCaseManifest.suites.values.reduce(0) { $0 + $1.count }, PendingSpecCaseManifest.contracts.count)
        XCTAssertTrue(PendingSpecCaseManifest.suites.values.allSatisfy { $0.count > 0 && !$0.reason.isEmpty })
        XCTAssertTrue(Set(SpecCaseManifest.contracts.keys).isDisjoint(with: Set(PendingSpecCaseManifest.contracts.keys)))
        XCTAssertThrowsError(try PendingSpecCaseManifest.validate(id: "offline-job.invented", suite: "offline-job", operation: "job"))
        let pendingID = try XCTUnwrap(PendingSpecCaseManifest.contracts.keys.first)
        XCTAssertThrowsError(try PendingSpecCaseManifest.validate(id: pendingID, suite: "unknown-suite", operation: "unknown-operation"))
        XCTAssertThrowsError(try SpecCaseManifest.validate(id: "music-session.invented",suite: "music-session",operation: "session"))
        let id = try XCTUnwrap(SpecCaseManifest.contracts.keys.first)
        XCTAssertThrowsError(try SpecCaseManifest.validate(id: id,suite: "unknown-suite",operation: "unknown-operation"))
    }
    func testPendingContractsRejectMalformedEnvelopes() throws {
        XCTAssertThrowsError(try PendingSpecCaseManifest.validateEnvelope(["input": [:]], suite: "playback-settings"))
        XCTAssertThrowsError(try PendingSpecCaseManifest.validateEnvelope(["input": [:], "expected": true, "steps": []], suite: "playback-start"))
        XCTAssertThrowsError(try PendingSpecCaseManifest.validateEnvelope(["state": [:], "steps": []], suite: "offline-job"))
        XCTAssertThrowsError(try PendingSpecCaseManifest.validateEnvelope(["state": [:], "steps": [["event": [:]]]], suite: "offline-job"))
        XCTAssertThrowsError(try PendingSpecCaseManifest.validateEnvelope(["operation": "budget", "state": NSNull(), "steps": [["event": [:], "expected": ["ok": true]]]], suite: "offline-budget"))
        XCTAssertNoThrow(try PendingSpecCaseManifest.validateEnvelope(["operation": "outbox", "state": NSNull(), "steps": [["event": [:], "expected": ["ok": true]]]], suite: "offline-outbox"))
    }
    func testSeasonRetentionRequiresTheSameMountedCard() {
        XCTAssertTrue(DetailAvailability.retainsSeasonFocus(selectedSection: "seasons", restored: true, semanticsRevealed: true, selectedId: "specials", seasonIds: ["specials", "s1"]))
        XCTAssertFalse(DetailAvailability.retainsSeasonFocus(selectedSection: "seasons", restored: true, semanticsRevealed: true, selectedId: "specials", seasonIds: ["replacement"]))
        XCTAssertFalse(DetailAvailability.retainsSeasonFocus(selectedSection: "seasons", restored: true, semanticsRevealed: false, selectedId: "specials", seasonIds: ["specials"]))
    }
    func testEveryHeldGridMoveEndsEvenAfterFailureOrAnEmptyPage() {
        for count in 1...24 {
            for index in 0..<count {
                XCTAssertNotEqual(GridNavigation.holdRelease(index: index, columns: 5, count: count), .hold)
                XCTAssertNotEqual(GridNavigation.holdRelease(index: index, columns: 5, count: count, pageFailed: true), .hold)
            }
        }
        XCTAssertEqual(GridNavigation.verticalMove(index: 4, columns: 5, count: 8, down: true, loadingMore: true), .hold)
        XCTAssertEqual(GridNavigation.holdRelease(index: 4, columns: 5, count: 8), .card(7))
        XCTAssertEqual(GridNavigation.holdRelease(index: 7, columns: 5, count: 8, pageFailed: true), .pageRetry)
        XCTAssertEqual(GridNavigation.holdRelease(index: 0, columns: Int.max, count: 1), .stay)
    }
    func testCopyingVideoSuppressesDeviceNoticeButBurningCaptionsStillExplainsIt() {
        let source = MediaSource(id: "source")
        XCTAssertNil(ConversionNotice.of(method: "Transcode", url: "https://media.example.test/video?VideoCodec=copy", source: source, reasons: ["VideoCodecNotSupported"]))
        let notice = ConversionNotice.of(method: "Transcode", url: "https://media.example.test/video?VideoCodec=h264", source: source, reasons: ["VideoCodecNotSupported"], device: "this TV")
        XCTAssertEqual(notice?.fix, "A 1080p H.264 copy would play as it is.")
        XCTAssertEqual(notice?.reason, "Its video format won't play on this TV, so the server converts it.")
        XCTAssertNil(ConversionNotice.of(method: "Transcode", url: "https://media.example.test/video", source: source, reasons: ["ContainerBitrateExceedsLimit"]))
    }
    /// Seen on an iPhone: with picture subtitles the server blames an HEVC format the same device had just played as it was.
    func testANoticeDoesNotBlameAFormatTheDevicePlays() throws {
        let source = try JSONDecoder().decode(MediaSource.self, from: Data(#"{"Id":"a","MediaStreams":[{"Type":"Video","Index":0,"Codec":"hevc"},{"Type":"Subtitle","Index":1,"Codec":"pgssub","DeliveryMethod":"Encode"}]}"#.utf8))
        func reason(_ codes: [String], subtitles: Int? = nil, hevc: Int = 153, copied: Bool = false) -> String? {
            var decision = PlayDecision(itemID: "a", url: URL(string: "https://media.example.test/master.m3u8?VideoCodec=h264")!, method: .transcode, source: source, subtitleIndex: subtitles, transcodeReasons: codes)
            decision.copiesPicture = copied
            return ConversionNotice.of(decision, subtitleIndex: subtitles ?? -1, device: "iPhone", plays: AppleVideo(hevcLevel: hevc))?.reason
        }
        let format = "Its video format won't play on iPhone, so the server converts it."
        XCTAssertEqual(reason(["VideoCodecNotSupported", "SubtitleCodecNotSupported"], subtitles: 1), "The selected subtitles must be burned in for iPhone.")
        XCTAssertEqual(reason(["VideoCodecNotSupported", "SubtitleCodecNotSupported"], subtitles: 1, hevc: 0), format)
        XCTAssertEqual(reason(["ContainerNotSupported", "VideoCodecNotSupported"]), "It wouldn't play on iPhone as it is, so the server converts it.")
        XCTAssertNil(reason(["VideoCodecNotSupported", "ContainerBitrateExceedsLimit"]))
        XCTAssertNil(reason(["VideoCodecNotSupported"], copied: true))
    }
    func testEveryVideoNoticeExplainsOngoingConversionAndRetainsItsSpecificRemedy() throws {
        let cases = [
            ("VideoCodecNotSupported", "A 1080p H.264 copy"),
            ("VideoRangeTypeNotSupported", "An SDR copy"),
            ("VideoProfileNotSupported", "An 8-bit 1080p H.264 copy"),
            ("VideoResolutionNotSupported", "A 1080p copy"),
            ("VideoFramerateNotSupported", "A 30 fps copy"),
            ("InterlacedVideoNotSupported", "A deinterlaced copy"),
            ("AnamorphicVideoNotSupported", "A square-pixel copy"),
            ("VideoRotationNotSupported", "An upright copy")
        ]
        for (code, copy) in cases {
            let notice = try XCTUnwrap(ConversionNotice.of(method: "Transcode", url: "https://media.example.test/video?VideoCodec=h264", source: MediaSource(id: "source"), reasons: [code], device: "this phone"))
            XCTAssertEqual(notice.title, "Converting this video for this phone", code)
            XCTAssertTrue(notice.reason.contains("this phone"), code)
            let visibleBody = "\(notice.reason) \(notice.fix) Don’t show again this viewing"
            XCTAssertLessThanOrEqual(visibleBody.split(separator: " ").count, 30, code)
            // Main's copy (spec playback-information vectors): the video still plays; the remedy names the copy.
            XCTAssertEqual(notice.fix, "\(copy) would play as it is.")
        }
    }
    func testNewOperationsRejectMalformedPolicyInputs() async throws {
        let runner = SpecVectorTests()
        for (operation, input) in [
            ("conversion-notice", ["method":"bad", "url":"https://media.example.test", "reasons":[], "device":"this TV"] as [String:Any]),
            ("grid-vertical-outcome", ["index":0,"columns":4,"count":3,"down":"true","loadingMore":false]),
            ("grid-vertical-unknown", [:])
        ] {
            do { _ = try await runner.execute(operation,input:input,context:[:]); XCTFail("Accepted malformed \(operation)") } catch { }
        }
    }
    func testQueueRejectsUnknownAutomaticEntryAndMalformedInt64() throws {
        let state: [String:Any] = ["server":"s","viewer":"v","entries":[["id":"a","media":"m"]],"order":["a"],"current":"a","automatic":["missing"]]
        XCTAssertThrowsError(try ControlReducers.reduce(suite:"queue-edit",operation:"queue",state:state,event:["op":"pause"]))
        for value in ["01","9223372036854775808","-0"] {
            XCTAssertThrowsError(try ControlReducers.reduce(suite:"queue-edit",operation:"queue",state:["server":"s","viewer":"v"],event:["op":"pause","revision":value]))
        }
    }
}
