// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

final class LibraryQueryTests: XCTestCase {
    private func params(_ query: LibraryQuery) -> [String: String] {
        Dictionary(query.queryItems(startIndex: 100, limit: 100, fields: "F").map { ($0.name, $0.value ?? "") }, uniquingKeysWith: { a, _ in a })
    }

    func testMovieLibraryListsMoviesRecursivelySoFoldersDontLeak() {
        let p = params(LibraryQuery(parentID: "lib", collectionType: "movies"))
        XCTAssertEqual(p["includeItemTypes"], "Movie")
        XCTAssertEqual(p["recursive"], "true")
        XCTAssertEqual(p["startIndex"], "100")
        XCTAssertEqual(p["sortBy"], "SortName")
    }

    func testUnknownLibraryBrowsesDirectChildren() {
        let p = params(LibraryQuery(parentID: "lib", collectionType: nil))
        XCTAssertNil(p["includeItemTypes"])
        XCTAssertNil(p["recursive"])
    }

    func testNonNameSortsBreakTiesByNameAndFiltersAreStable() {
        var q = LibraryQuery(parentID: "lib", collectionType: "tvshows")
        q.sort = .dateAdded; q.descending = true
        q.facets.favorite = true; q.facets.unwatched = true; q.facets.genre = "Drama"
        let p = params(q)
        XCTAssertEqual(p["sortBy"], "DateCreated,SortName")
        XCTAssertEqual(p["sortOrder"], "Descending")
        XCTAssertEqual(p["isPlayed"], "false")
        XCTAssertEqual(p["isFavorite"], "true")
        XCTAssertEqual(p["genres"], "Drama")
    }

    /// The server ignores a name it doesn't know, so a wrong one would quietly show everything.
    func testEveryFilterAsksTheServerInItsOwnWords() {
        var q = LibraryQuery(parentID: "lib", collectionType: "movies")
        q.facets.inProgress = true; q.facets.tag = "heist"
        q.facets.audio = FilterLanguage(name: "English", codes: ["en", "eng"])
        q.facets.subtitles = FilterLanguage(name: "French", codes: ["fre"])
        q.facets.hasSubtitles = true; q.facets.hasTrailer = true; q.facets.hasExtras = true
        q.facets.resolution = .uhd
        var p = params(q)
        XCTAssertEqual(p["filters"], "IsResumable"); XCTAssertEqual(p["tags"], "heist")
        XCTAssertEqual(p["audioLanguages"], "en,eng"); XCTAssertEqual(p["subtitleLanguages"], "fre")
        XCTAssertEqual(p["hasSubtitles"], "true"); XCTAssertEqual(p["hasTrailer"], "true"); XCTAssertEqual(p["hasSpecialFeature"], "true")
        XCTAssertEqual(p["minWidth"], "3840"); XCTAssertNil(p["is4K"])

        // A show has no width of its own; its episodes do.
        q = LibraryQuery(parentID: "lib", collectionType: "tvshows")
        q.facets.resolution = .uhd; q.facets.status = .ended; q.facets.watched = true
        p = params(q)
        XCTAssertEqual(p["is4K"], "true"); XCTAssertNil(p["minWidth"])
        XCTAssertEqual(p["seriesStatus"], "Ended"); XCTAssertEqual(p["isPlayed"], "true")
        q.facets.resolution = .hd
        XCTAssertEqual(params(q)["isHd"], "true"); XCTAssertNil(params(q)["minWidth"])
    }

    func testALanguageIsOneChoiceHoweverItsFilesSpellIt() {
        let facets = [("French (fre)", "fre"), ("English (eng)", "eng"), ("English (en)", "en"), ("Unknown (und)", "")].map { LanguageFacet(name: $0.0, value: $0.1) }
        XCTAssertEqual(LanguageFacet.languages(facets, label: PlaybackTrackLabels.language),
                       [FilterLanguage(name: "English", codes: ["eng", "en"]), FilterLanguage(name: "French", codes: ["fre"])])
    }

    func testPageSizeIsBounded() {
        let items = LibraryQuery(parentID: "lib", collectionType: "movies").queryItems(startIndex: -5, limit: 10_000, fields: "F")
        XCTAssertEqual(items.first { $0.name == "limit" }?.value, "200")
        XCTAssertEqual(items.first { $0.name == "startIndex" }?.value, "0")
    }
}
