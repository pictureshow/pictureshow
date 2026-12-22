// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class CatalogPortPolicyTests: XCTestCase {
    func testOptionalRowsStayHiddenAcrossEditorReloadAndDoNotBlockLaterRows() throws {
        var settings = HomePreferences(mergeWatching: false)
        let key = "personal:people"
        settings.order = [key, "latest"]
        let latest = HomeRow(id: "latest", title: "New", items: [MediaItem(id: "m")])
        XCTAssertEqual(Catalog.homeRowsSoFar(rows: [latest], pending: [key], preferences: settings), [latest])
        settings.toggleHomeRowVisibility(key)
        let restored = try JSONDecoder().decode(HomePreferences.self, from: JSONEncoder().encode(settings))
        XCTAssertTrue(restored.isHomeRowVisible(key))
        XCTAssertEqual(Catalog.homeRowsSoFar(rows: [latest], pending: [key], preferences: restored), [])
    }

    func testOverflowInFirstRecommendationCategoryStaysOutOfLaterRows() throws {
        let raw = #"[{"Items":[{"Id":"1"},{"Id":"2"}]},{"Items":[{"Id":"2"},{"Id":"3"}]}]"#
        let groups = try JSONDecoder().decode([MovieRecommendation].self, from: Data(raw.utf8))
        let rows = Catalog.movieRecommendationRows(groups, maxItems: 1)
        XCTAssertEqual(rows.map { $0.items.map(\.id) }, [["1"], ["3"]])
        XCTAssertEqual(Catalog.movieRecommendationRows(groups, keyPrefix: "single", maxRows: 1).first?.id, "single")
    }

    func testRepeatedLabelAndLiteralMarkupAreOnlyDecodedOnce() throws {
        let raw = #"{"Id":"v","Type":"Episode","Name":"S01E02 - &lt;br&gt; &amp;amp;","ParentIndexNumber":1,"IndexNumber":2}"#
        var item = try JSONDecoder().decode(MediaItem.self, from: Data(raw.utf8))
        XCTAssertEqual(item.displayEpisodeTitle, "<br> &amp;")
        item.indexNumber = 3
        XCTAssertEqual(item.displayEpisodeTitle, "S01E02 - <br> &amp;")
    }

    func testFilteredLetterCountAndPlaybackOrderShareTheSameScope() {
        let filter = MusicFilter(favorites: true, genreID: "g", decade: 2010)
        let count = MusicCatalog.letterRequest("B", section: .artists, library: "scope", filter: filter)
        let page = MusicCatalog.browse(.artists, library: "scope", filter: filter, start: 50)
        for key in ["parentId", "sortBy", "sortOrder", "isFavorite", "genreIds", "years"] {
            XCTAssertEqual(try XCTUnwrap(count.parameters[key]), page.parameters[key])
        }
        XCTAssertEqual(count.parameters["nameLessThan"], "b")
        XCTAssertEqual(page.parameters["startIndex"], "50")
    }

    func testSyncedLyricPauseSurvivesSortingAndTiedLinesUseFirst() throws {
        let raw = #"{"Lyrics":[{"Start":30000,"Text":"Later"},{"Start":10000,"Text":"First"},{"Start":20000},{"Start":30000,"Text":"Echo"}]}"#
        let response = try JSONDecoder().decode(LyricsResponse.self, from: Data(raw.utf8))
        let lyrics = try XCTUnwrap(MusicLyrics(response))
        XCTAssertTrue(lyrics.synced)
        XCTAssertEqual(lyrics.lines.map(\.text), ["First", "", "Later", "Echo"])
        XCTAssertEqual(lyrics.line(at: 2), 1)
        XCTAssertEqual(lyrics.line(at: 3), 2)
    }
}
