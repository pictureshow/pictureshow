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

extension HomeReachTests {
    @MainActor func testForegroundProbesAndSteadyRecovery() async throws {
        var waits: [Int64] = []
        var replies = [false, false, true]
        var reads = 0
        let retry = HomeReachRetry { ms in
            if replies.isEmpty && ms != 60_000 { throw CancellationError() }
            waits.append(ms)
        }
        try await retry.run(inFront: false, unreachable: true, serverAnswers: { XCTFail(); return false }, retry: { XCTFail() })
        XCTAssertTrue(waits.isEmpty)
        do {
            try await retry.run(inFront: true, unreachable: true, serverAnswers: { replies.removeFirst() }, retry: { reads += 1 })
        } catch is CancellationError {}
        XCTAssertEqual(waits, [3000, 5000, 10000])
        XCTAssertEqual(reads, 1)
        try await retry.run(inFront: true, unreachable: false, serverAnswers: { XCTFail(); return false }, retry: { XCTFail() })
        replies = [true]
        do {
            try await retry.run(inFront: true, unreachable: true, serverAnswers: { replies.removeFirst() }, retry: { reads += 1 })
        } catch is CancellationError {}
        XCTAssertEqual(waits.suffix(2), [60000, 3000])
        XCTAssertEqual(reads, 2)
    }

    @MainActor func testOneBrokenShelfStopsAfterThreeReadsUntilAnotherOutage() async throws {
        var answers = [true, true, true, true, true]
        var reads = 0
        let retry = HomeReachRetry { delay in
            if answers.isEmpty && delay != 60_000 { throw CancellationError() }
        }
        func run() async {
            try? await retry.run(inFront: true, unreachable: true, serverAnswers: {
                answers.removeFirst()
            }, retry: { reads += 1 })
        }
        await run()
        XCTAssertEqual(reads, 3)
        answers = [true]
        await run()
        XCTAssertEqual(reads, 3)
        answers = [false, true, true, true, true]
        await run()
        XCTAssertEqual(reads, 6)
        try await retry.run(inFront: true, unreachable: false, serverAnswers: { XCTFail(); return false }, retry: { XCTFail() })
        answers = [true]
        await run()
        XCTAssertEqual(reads, 7)
    }

    func testRefreshingPendingArtKeepsClockButInvalidatesOldTag() throws {
        var a = MediaItem(id: "a")
        var b = MediaItem(id: "b")
        a.imageTags = ["Logo": "first"]
        b.imageTags = ["Logo": "old"]
        var hero = HeroSwitch(settleMillis: 70, budgetMillis: 280)
        hero.focus(a, nowMillis: 0)
        hero.focus(b, nowMillis: 15)
        hero.artSettled(try XCTUnwrap(b.heroLogo), nowMillis: 30)
        b.imageTags = ["Logo": "new"]
        hero.focus(b, nowMillis: 45)
        XCTAssertEqual(hero.nextWakeMillis(nowMillis: 45), 85)
        hero.tick(nowMillis: 85)
        XCTAssertEqual(hero.shown?.id, a.id)
        XCTAssertEqual(hero.wantedArt(nowMillis: 85).first?.tag, "new")
        hero.tick(nowMillis: 295)
        XCTAssertEqual(hero.shown?.id, b.id)
    }

    func testOnlyViewerChoicesRequestQualityChanges() throws {
        var requests: [Int?] = []
        var state = ViewingQuality(quality: PlaybackQuality(), ceiling: 80_000_000, stream: 63_000_000) {
            requests.append($0)
        }
        state.bandwidth(15_000_000, nowMs: 100)
        XCTAssertNotNil(state.cue.visible)
        XCTAssertTrue(try XCTUnwrap(state.detail(for: nil, network: .remote)).contains(XCTUnwrap(state.cue.fact)))
        state.tick(nowMs: 5099)
        XCTAssertNotNil(state.cue.visible)
        state.tick(nowMs: 5100)
        XCTAssertNil(state.cue.visible)
        XCTAssertTrue(requests.isEmpty)
        try state.choose(20, nowMs: 5101)
        XCTAssertEqual(requests, [20])
        XCTAssertNil(state.cue.fact)
    }
}
