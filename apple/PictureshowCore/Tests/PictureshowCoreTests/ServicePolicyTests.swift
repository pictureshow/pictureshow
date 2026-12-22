// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class ServicePolicyTests: XCTestCase {
    func testReplacementPreservesOrderAndProtectsValues() throws {
        let header = try CustomHeader.validate(name: "X-First", value: "original").get()
        let second = try CustomHeader.validate(name: "X-Second", value: "other").get()
        let replacement = try CustomHeader.validate(name: "x-first", value: "edited").get()
        XCTAssertEqual(replacement.merged(into: [header, second]), [replacement, second])
        XCTAssertFalse(String(reflecting: [header]).contains(header.value))
        XCTAssertThrowsError(try CustomHeader.validate(name: "if-Range", value: "ignored").get())
        XCTAssertThrowsError(try CustomHeader.validate(name: String(repeating: "x", count: 129), value: "ignored").get())
        XCTAssertThrowsError(try CustomHeader.validate(name: "X-Long", value: String(repeating: "x", count: 4097)).get())
    }

    func testDraftBoundToAuthenticatedOrigin() throws {
        let key = "https://" + UUID().uuidString.lowercased()
        let headers = [try CustomHeader.validate(name: "X-Test", value: "sample").get()]
        let draft = try XCTUnwrap(SignInHeaders(origin: key, headers: headers))
        XCTAssertTrue(draft.matches(serverURL: key + "/path"))
        XCTAssertFalse(draft.matches(serverURL: key + ":8080"))
        XCTAssertNil(SignInHeaders(origin: key + "/path", headers: headers))
        XCTAssertNil(SignInHeaders(origin: key, headers: []))
        XCTAssertEqual(ServerHeaders.retainedOrigins([key, key], serverURLs: [key]), [key])
    }

    func testWatchedDateComparedBelowOneMillisecondAcrossZones() throws {
        let local = "2026-01-01T10:00:00.000000002Z"
        let entry = OfflineOutboxEntry(server: "s", viewer: "v", itemId: "i", base: OfflineUserData(), watchedAt: local)
        func compare(_ time: String) throws -> OfflineOutboxResult {
            try reduceOfflineOutbox(entry, OfflineOutboxEvent(op: "server-state", current: OfflineUserData(lastPlayedDate: time)))
        }
        XCTAssertEqual(try compare("2026-01-01T11:00:00.000000001+01:00").write?.lastPlayedDate, local)
        XCTAssertEqual(try compare("2026-01-01T11:00:00.000000002+01:00").effect, "ack")
        XCTAssertEqual(try compare("2026-01-01T11:00:00.000000003+01:00").effect, "ack")
    }

    func testReorderedSubsetAndMissingQueueEntry() {
        let q = CastPolicies.queue(entries: ["a", "b", "c"], media: ["one", "two", "three"], current: "b",
                                   receiverOrder: ["c", "a"], repeatMode: "invalid")
        XCTAssertEqual(q.item, "two")
        XCTAssertEqual(q.order, ["c", "a"])
        XCTAssertEqual(q.repeatMode, "off")
        XCTAssertNil(q.next)
        XCTAssertNil(q.previous)
        XCTAssertNil(q.reason)
    }
}
