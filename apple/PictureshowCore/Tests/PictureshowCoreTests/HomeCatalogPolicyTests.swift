// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class HomeCatalogPolicyTests: XCTestCase {
    func testLegacyAccountAndHomeDocumentsDecodeWithoutNewFields() throws {
        let json = #"{"server":{"url":"https://example.invalid","id":"s","name":"Server","version":"12"},"userId":"u","username":"Viewer","accessToken":"token","deviceID":"d"}"#
        let account = try JSONDecoder().decode(Account.self, from: Data(json.utf8))
        XCTAssertFalse(account.signedOut)
        XCTAssertEqual(try JSONDecoder().decode(HomePreferences.self, from: Data("{}".utf8)).mergeWatching, true)
        var p = HomePreferences(mergeWatching: false); p.landing = "libraries"
        let before: [String: JSONValue] = ["CustomPrefs": .object(["other-client": .string("keep")]), "future": .integer(42)]
        let after = try Catalog.homePreferencesDocument(before: before, preferences: p)
        XCTAssertEqual(Catalog.readHomePreferences(document: after), p)
        XCTAssertEqual(after["future"], .integer(42))
        if case .object(let custom) = after["CustomPrefs"] { XCTAssertEqual(custom["other-client"], .string("keep")) }
        else { XCTFail("Lost custom preferences") }
    }
    /// The Home document is shared with every device of the viewer. An edit here must not undo what another app wrote in it.
    func testAnEditOfHomeKeepsWhatOtherAppsWrote() throws {
        let saved = #"{"order":["libraries"],"libraries":{"films":{"sortBy":"Runtime","wide":true,"size":"Large"}},"nextUp":{"days":30,"rewatches":true},"later":7}"#
        let before: [String: JSONValue] = ["CustomPrefs": .object(["pictureshow.home.v1": .string(saved)])]
        func layout(_ edit: (inout HomePreferences) -> Void) throws -> [String: JSONValue] {
            var home = try XCTUnwrap(Catalog.readHomePreferences(document: before))
            edit(&home)
            guard case .object(let custom) = try Catalog.homePreferencesDocument(before: before, preferences: home)["CustomPrefs"],
                  let text = custom["pictureshow.home.v1"]?.string else { throw ClientError.invalidResponse }
            return try JSONDecoder().decode([String: JSONValue].self, from: Data(text.utf8))
        }
        let merged = try layout { $0.mergeWatching = false }
        XCTAssertEqual(merged["later"], .integer(7))
        XCTAssertEqual(merged["nextUp"], .object(["days": .integer(30), "rewatches": .bool(true)]))
        guard case .object(let libraries) = merged["libraries"], case .object(let films) = libraries["films"] else { return XCTFail("Lost the libraries") }
        XCTAssertEqual(films["wide"], .bool(true)); XCTAssertEqual(films["size"], .string("Large")); XCTAssertEqual(films["sortBy"], .string("Runtime"))
        XCTAssertEqual(try layout { $0.nextUp = NextUpRule() }["nextUp"], .object(["days": .null, "rewatches": .bool(false)]), "Never replaces a number")
    }
    func testMissingDatesAndCaseInsensitiveVirtualValues() {
        var missing = MediaItem(id: "virtual", type: "Episode"); missing.locationType = "vIrTuAl"
        for date in [nil, "2027-00-15", "2027-13-01", "2027-01-00", "2027-01-32", "bad"] {
            missing.premiereDate = date
            XCTAssertEqual(Catalog.missingItemLabel(item: missing, today: "2026-11-16"), "Not in your library")
        }
        XCTAssertNil(Catalog.detailPlayItem(item: missing, nextUp: [], episodes: []))
        let present = MediaItem(id: "present", type: "Episode")
        var season = MediaItem(id: "season", type: "Season"); season.locationType = nil
        XCTAssertEqual(Catalog.detailPlayItem(item: season, nextUp: [missing], episodes: [missing, present])?.id, "present")
    }
    func testLocalCommitFailurePreventsRemoteWrite() async {
        var remoteWrites = 0
        let before = HomePreferences(), next = HomePreferences(mergeWatching: false)
        let result = await HomePreferenceCommit.change(current: before, next: next, saveLocal: { _, _ in throw ClientError.invalidResponse }) { remoteWrites += 1 }
        XCTAssertEqual(remoteWrites, 0)
        XCTAssertEqual(result.preferences, before)
        XCTAssertTrue(result.warned)
        XCTAssertFalse(result.pending)
    }
}
