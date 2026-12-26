// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import XCTest
import PictureshowCore
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

final class PlayerExtrasAppTests: XCTestCase {
    /// PLAY-17/PLAY-30: what a viewing does at its physical end. With the countdown Off the card waits for Play now
    /// (it used to close the player); Hide and a last episode close; a due "still watching?" asks.
    func testNaturalEndWaitsOnTheCardWhenTheCountdownIsOff() {
        XCTAssertEqual(NaturalEndAction.decide(hasNext: true, cardDismissed: false, automatic: false, stillWatchingDue: false), .waitForPlayNow)
        XCTAssertEqual(NaturalEndAction.decide(hasNext: true, cardDismissed: false, automatic: false, stillWatchingDue: true), .waitForPlayNow)
        XCTAssertEqual(NaturalEndAction.decide(hasNext: true, cardDismissed: false, automatic: true, stillWatchingDue: false), .playNext)
        XCTAssertEqual(NaturalEndAction.decide(hasNext: true, cardDismissed: false, automatic: true, stillWatchingDue: true), .askStillWatching)
        XCTAssertEqual(NaturalEndAction.decide(hasNext: true, cardDismissed: true, automatic: true, stillWatchingDue: false), .close)
        XCTAssertEqual(NaturalEndAction.decide(hasNext: true, cardDismissed: true, automatic: false, stillWatchingDue: false), .close)
        XCTAssertEqual(NaturalEndAction.decide(hasNext: false, cardDismissed: false, automatic: true, stillWatchingDue: false), .close)
    }

    /// SUB-DL-01: a title page offers Find subtitles only for a playable video on the server.
    func testFindSubtitlesIsOfferedForVideosWithAFileOnly() {
        for type in ["Movie", "Episode", "Video", "MusicVideo"] {
            var item = MediaItem(id: "v", type: type)
            XCTAssertFalse(SubtitleDownloadOffer.offered(item), "\(type) with no file")
            item.mediaSources = [MediaSource(id: "src")]
            XCTAssertTrue(SubtitleDownloadOffer.offered(item), type)
            item.locationType = "Virtual"
            XCTAssertFalse(SubtitleDownloadOffer.offered(item), "missing \(type)")
        }
        for type in ["Series", "Season", "Audio", "TvChannel", "BoxSet"] {
            var item = MediaItem(id: "x", type: type)
            item.mediaSources = [MediaSource(id: "src")]
            XCTAssertFalse(SubtitleDownloadOffer.offered(item), type)
        }
    }

    func testComputedCaptionsPlayWithoutBecomingASavedSelection() throws {
        var item = PlayDecision(itemID: "episode", url: URL(fileURLWithPath: "/movie"),
                                method: .directPlay, source: MediaSource(id: "source"),
                                audioIndex: 8, subtitleIndex: 3)
        var picks = ViewerPicks()
        picks.carried(audio: true, subtitle: false)
        let report = picks.reported(item)
        XCTAssertEqual(report.audioIndex, 8)
        XCTAssertNil(report.subtitleIndex)
        XCTAssertEqual(item.subtitleIndex, 3)
        item.subtitleIndex = -1
        picks.pick(.subtitle, at: 0, reopens: false, current: 3)
        XCTAssertEqual(picks.reported(item).subtitleIndex, -1)
    }

    /// PLAY-36: a trailer that can't be opened is passed over and the film starts, once; one left by closing starts nothing.
    @MainActor func testTrailersThatFailNeverKeepTheFilm() async throws {
        let started = expectation(description: "the film starts")
        started.assertForOverFulfill = true
        var asked: [String] = [], released: [String] = []
        let prelude = Prelude([MediaItem(id: "gone"), MediaItem(id: "broken")]) { title in
            asked.append(title.id)
            if title.id == "gone" { throw ClientError.sourceNotFound }
            let file = URL(fileURLWithPath: "/nowhere/trailer.mp4")
            return (PlayDecision(itemID: title.id, url: file, method: .directPlay, source: MediaSource(id: title.id)), AVPlayerItem(url: file))
        } ended: { released.append($0.itemID) } over: { started.fulfill() }
        prelude.start()
        await fulfillment(of: [started], timeout: 20)
        prelude.skip()
        XCTAssertEqual(asked, ["gone", "broken"])
        XCTAssertEqual(released, ["broken"])

        let closed = Prelude([MediaItem(id: "one")]) { _ in throw ClientError.network } ended: { _ in } over: { XCTFail("a film was started after closing") }
        closed.stop()
        closed.start()
        try await Task.sleep(for: .milliseconds(300))
    }
}
