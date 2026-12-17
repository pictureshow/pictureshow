// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
import PictureshowCore
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

final class CatalogPresentationTests: XCTestCase {
    func testMissingEpisodeNeverOffersPlayOrRestartEvenWithSavedProgress() {
        for type in ["Episode", "Movie", "Video"] {
            var item = MediaItem(id: "missing", type: type, userData: ItemUserData(playbackPositionTicks: 99))
            item.locationType = "Virtual"
            XCTAssertFalse(CatalogPresentation.offersPlayback(item))
            XCTAssertFalse(CatalogPresentation.offersRestart(item))
            XCTAssertNotNil(CatalogPresentation.missingLabel(item))
            item.locationType = "FileSystem"
            XCTAssertTrue(CatalogPresentation.offersPlayback(item))
            XCTAssertTrue(CatalogPresentation.offersRestart(item))
        }
    }

    func testSeasonControlNamesAndResumesFirstUnfinishedAvailableEpisode() throws {
        let season = MediaItem(id: "season", type: "Season")
        var missing = MediaItem(id: "e1", type: "Episode")
        missing.locationType = "Virtual"
        let watched = MediaItem(id: "e2", type: "Episode", userData: ItemUserData(played: true))
        var unfinished = MediaItem(id: "e3", name: "Episode 3", type: "Episode", userData: ItemUserData(playbackPositionTicks: 99))
        unfinished.parentIndexNumber = 2; unfinished.indexNumber = 3
        let target = try XCTUnwrap(Catalog.detailPlayItem(item: season, nextUp: [], episodes: [missing, watched, unfinished]))
        XCTAssertEqual(target.id, "e3")
        XCTAssertEqual(CatalogPresentation.playLabel(container: season, target: target), "Resume S2 E3 · Episode 3")
        XCTAssertNil(Catalog.detailPlayItem(item: season, nextUp: [], episodes: [missing]))
    }

    /// PLAY-17 (Android DetailFinishedLineTest): the page open under the player shows the line, a later visit doesn't,
    /// leaving that page ends it, and a new viewing ends an earlier one.
    func testFinishedLineBelongsToThePageTheViewingReturnsTo() {
        var ledger = FinishedViewings()
        let film = MediaItem(id: "film", name: "Invented film", type: "Movie")
        let under = ledger.serial
        XCTAssertNil(ledger.line(detailID: "film", arrival: under))
        ledger.finished(film)
        XCTAssertEqual(ledger.line(detailID: "film", arrival: under), "Finished. You watched Invented film to the end.")
        XCTAssertNil(ledger.line(detailID: "film", arrival: ledger.serial), "a page opened after the end is a later visit")
        ledger.clear(detailID: "other")
        XCTAssertNotNil(ledger.line(detailID: "film", arrival: under), "an unrelated page leaving keeps the line")
        ledger.clear(detailID: "film")
        XCTAssertNil(ledger.line(detailID: "film", arrival: under))

        var finale = MediaItem(id: "finale", name: "  Invented finale ", type: "Episode")
        finale.seriesId = "series"; finale.seasonId = "season"
        ledger.finished(finale)
        XCTAssertEqual(ledger.line(detailID: "series", arrival: under), "Finished. You watched Invented finale to the end.")
        XCTAssertNotNil(ledger.line(detailID: "season", arrival: under))
        XCTAssertNil(ledger.line(detailID: "film", arrival: under))
        ledger.clear()
        XCTAssertNil(ledger.line(detailID: "series", arrival: under), "a new viewing ends an earlier line")
    }

    func testFinishedPagePlaysAgainButASeriesKeepsNamingItsEpisode() {
        let film = MediaItem(id: "film", type: "Movie", userData: ItemUserData(playbackPositionTicks: 744 * 10_000_000))
        XCTAssertEqual(CatalogPresentation.playLabel(container: film, target: film), "Resume from 12:24")
        XCTAssertEqual(CatalogPresentation.playLabel(container: film, target: film, finished: true), "Play again")
        let series = MediaItem(id: "series", type: "Series")
        var first = MediaItem(id: "e1", name: "Pilot", type: "Episode")
        first.parentIndexNumber = 1; first.indexNumber = 1
        XCTAssertEqual(CatalogPresentation.playLabel(container: series, target: first, finished: true), "Play S1 E1 · Pilot")
    }

    func testHomeCacheSurvivesReloadAndKeepsViewersSeparate() throws {
        let defaults = try XCTUnwrap(UserDefaults(suiteName: "pictureshow.catalog.tests.\(UUID().uuidString)"))
        let layouts = ["server|a": HomePreferences(mergeWatching: false), "server|b": HomePreferences()]
        HomeLayoutCache.save(layouts, defaults: defaults)
        HomeLayoutCache.savePending(["server|a"], defaults: defaults)
        XCTAssertEqual(HomeLayoutCache.pending(defaults: defaults), ["server|a"])
        XCTAssertEqual(HomeLayoutCache.load(defaults: defaults), layouts)
        XCTAssertTrue(HomePreferences().mergeWatching)
        defaults.removeObject(forKey: "home-layouts.v1")
        defaults.removeObject(forKey: "home-layouts.pending.v1")
    }

    func testExpiryAndVoluntarySignOutRemainDistinctAfterStorageRoundTrip() throws {
        let account = Account(server: Server(url: URL(string: "https://media.example.test")!), userId: "u", username: "User", accessToken: "token", deviceID: "d")
        let book = AccountBook.signIn(account, into: AccountSnapshot())
        let expired = AccountBook.expire(account.key, from: book)
        let signedOut = AccountBook.signOut(account.key, from: book)
        XCTAssertFalse(expired.accounts[0].signedOut)
        XCTAssertTrue(signedOut.accounts[0].signedOut)
        XCTAssertEqual(expired.accounts[0].accessToken, "")
        XCTAssertEqual(try JSONDecoder().decode(AccountSnapshot.self, from: JSONEncoder().encode(signedOut)), signedOut)
        XCTAssertFalse(AccountBook.signIn(account, into: signedOut).accounts[0].signedOut)
    }
}

/// The server can return 200 to one viewer and 403 to another for the exact same artwork URL.
private final class ViewerArtworkProtocol: URLProtocol {
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let allowed = request.value(forHTTPHeaderField: "Authorization")?.contains("allowed-viewer") == true
        let response = HTTPURLResponse(url: request.url!, statusCode: allowed ? 200 : 403, httpVersion: nil, headerFields: nil)!
        client?.urlProtocol(self, didReceive: response, cacheStoragePolicy: .notAllowed)
        if allowed {
            let image = Data(base64Encoded: "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGPY0OAAAANUAXFsXKemAAAAAElFTkSuQmCC")!
            client?.urlProtocol(self, didLoad: image)
        }
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

extension CatalogPresentationTests {
    func testProtectedArtworkCacheIsIsolatedBetweenViewersOnSameServer() async {
        let server = Server(url: URL(string: "https://pictures.example.test")!)
        let viewer = Account(server: server, userId: UUID().uuidString, username: "First", accessToken: "allowed-viewer", deviceID: "device")
        let other = Account(server: server, userId: UUID().uuidString, username: "Second", accessToken: "other-viewer", deviceID: "device")
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [ViewerArtworkProtocol.self]
        let client = JellyfinClient(deviceID: "device", session: URLSession(configuration: configuration))
        let url = server.url.appendingPathComponent("Items/art/Images/Primary")
        let loader = ArtworkLoader()
        let first = await loader.image(url, account: viewer, client: client)
        let second = await loader.image(url, account: other, client: client)
        let fromDisk = await ArtworkLoader().image(url, account: other, client: client)
        await loader.clear(viewer)
        await loader.clear(other)
        XCTAssertNotNil(first)
        XCTAssertNil(second)
        XCTAssertNil(fromDisk)
    }

    // MARK: Return from the player (core DetailReturn, Android CatalogReportedStopTest)

    private var minute: Int64 { 600_000_000 }

    /// The page under the player was read before playback (no position). Closing at 10:00 of a 20-minute film shows
    /// "Resume" from the first frame, a read that lands while the report is on its way keeps it, the old read keeps it
    /// after the report lands (no flash back), and the read after it shows the server's answer even where it differs.
    func testReturnShowsTheReportedStopUntilAReadAfterTheReportReplacesIt() {
        let film = MediaItem(id: "film", name: "Invented film", type: "Movie", userData: ItemUserData(isFavorite: true), runTimeTicks: 20 * minute)
        let before = DetailContent(item: film, readRevision: 3)
        var stops = ReturnStops()
        let token = stops.reported(itemID: film.id, stop: DetailReturn.reportedStop(positionTicks: 10 * minute, runtimeTicks: film.runTimeTicks, naturalEnd: false))

        let first = stops.shown(before).item
        XCTAssertEqual(first.userData.playbackPositionTicks, 10 * minute, "The first frame shows the reported stop, not the pre-playback read")
        XCTAssertEqual(CatalogPresentation.playLabel(container: first, target: first), "Resume from 10:00")
        XCTAssertTrue(CatalogPresentation.offersRestart(first))
        XCTAssertTrue(first.userData.isFavorite, "Only the stop is presented; the rest is the server's")
        // A read made while the report is on its way predates it.
        XCTAssertEqual(stops.shown(DetailContent(item: film, readRevision: 3)).item.userData.playbackPositionTicks, 10 * minute)

        stops.landed(itemID: film.id, token: token, revision: 4)
        XCTAssertEqual(stops.shown(before).item.userData.playbackPositionTicks, 10 * minute, "Until the fresh read lands the page doesn't flip back")
        let answered = MediaItem(id: "film", name: "Invented film", type: "Movie", userData: ItemUserData(played: true, isFavorite: true, playCount: 1), runTimeTicks: 20 * minute)
        XCTAssertEqual(stops.shown(DetailContent(item: answered, readRevision: 4)).item.userData, answered.userData, "Once the report landed the server's answer is shown as it is")
        XCTAssertEqual(stops.shown(DetailContent(item: film, readRevision: 4)).item.userData, film.userData)
    }

    /// The last episode of a season played to its end: ticked watched, the season shown watched, the series page names
    /// the episode after it; a later report's token is not settled by an earlier one.
    func testFinishedEpisodeShowsWatchedSeasonAndNextWhileItsReportIsPending() {
        func episode(_ id: String, _ index: Int, played: Bool = false) -> MediaItem {
            var item = MediaItem(id: id, name: "Episode \(index)", type: "Episode", userData: ItemUserData(played: played), runTimeTicks: 600_000_000)
            item.seriesId = "series"; item.seasonId = "s1"; item.indexNumber = index; item.parentIndexNumber = 1
            return item
        }
        let season = MediaItem(id: "s1", name: "Season 1", type: "Season", userData: ItemUserData(unplayedItemCount: 1))
        let episodes = [episode("e1", 1, played: true), episode("e2", 2, played: true), episode("e3", 3)]
        var stops = ReturnStops()
        var next = episode("e4", 1); next.seasonId = "s2"; next.parentIndexNumber = 2
        let stale = stops.reported(itemID: "e3", stop: DetailReturn.reportedStop(positionTicks: 300_000_000, runtimeTicks: 600_000_000, naturalEnd: false))
        let token = stops.reported(itemID: "e3", stop: DetailReturn.reportedStop(positionTicks: 600_000_000, runtimeTicks: 600_000_000, naturalEnd: true), next: next)
        stops.landed(itemID: "e3", token: stale, revision: 8)
        XCTAssertTrue(stops.pending("e3", readRevision: 9), "An earlier report landing doesn't settle a later one")

        let seasonPage = stops.shown(DetailContent(item: season, episodes: episodes, readRevision: 7))
        XCTAssertTrue(seasonPage.episodes[2].isWatched)
        XCTAssertTrue(seasonPage.item.userData.played, "A finished season shows watched while the report is on its way")
        XCTAssertEqual(Catalog.detailPlayItem(item: seasonPage.item, nextUp: [], episodes: seasonPage.episodes)?.id, "e1")
        var series = MediaItem(id: "series", name: "Invented series", type: "Series")
        series.isFolder = true
        let seriesPage = stops.shown(DetailContent(item: series, nextUp: episodes[2], readRevision: 7))
        XCTAssertEqual(seriesPage.nextUp?.id, "e4", "The series names the episode after the finished one")

        stops.landed(itemID: "e3", token: token, revision: 8)
        let fresh = stops.shown(DetailContent(item: season, episodes: episodes, readRevision: 8))
        XCTAssertFalse(fresh.item.userData.played, "After the report lands the server's season is shown as it is")
        XCTAssertFalse(fresh.episodes[2].isWatched)
        XCTAssertEqual(stops.shown(DetailContent(item: series, nextUp: episodes[2], readRevision: 8)).nextUp?.id, "e3")
    }

    /// A stop the server never took (its report failed, or a download's stop waits in the local outbox) stays shown over
    /// every read until the server says something newer about the item, or the viewer changes it here.
    func testUnconfirmedStopStaysUntilTheServerOrTheViewerSaysSomethingNewer() {
        let film = MediaItem(id: "f1lm-0001", name: "Invented film", type: "Movie", userData: ItemUserData(playbackPositionTicks: 2 * minute), runTimeTicks: 20 * minute)
        var stops = ReturnStops()
        let stop = DetailReturn.reportedStop(positionTicks: 10 * minute, runtimeTicks: film.runTimeTicks, naturalEnd: false)
        let token = stops.reported(itemID: film.id, stop: stop)
        stops.landed(itemID: film.id, token: token, revision: 4, acknowledged: false)
        XCTAssertEqual(stops.shown(DetailContent(item: film, readRevision: 9)).item.userData.playbackPositionTicks, 10 * minute,
                       "A read after an unconfirmed stop still shows the stop, not the server's stale 2:00")
        stops.superseded(["00000000000000000000000000000000"])
        XCTAssertEqual(stops.shown(DetailContent(item: film, readRevision: 9)).item.userData.playbackPositionTicks, 10 * minute)
        stops.superseded(["F1LM0001"])
        XCTAssertEqual(stops.shown(DetailContent(item: film, readRevision: 9)).item.userData, film.userData,
                       "The server's newer word on the item (ids compared without dashes or case) ends it")

        let again = stops.reported(itemID: film.id, stop: stop)
        stops.landed(itemID: film.id, token: again, revision: 10, acknowledged: false)
        stops.viewerChanged(film.id)
        XCTAssertEqual(stops.shown(DetailContent(item: film, readRevision: 11)).item.userData, film.userData, "The viewer's own change ends it")

        // A confirmed stop is not ended by a socket change; its own landed revision governs it.
        let confirmed = stops.reported(itemID: film.id, stop: stop)
        stops.superseded([film.id])
        XCTAssertTrue(stops.pending(film.id, readRevision: 11))
        stops.landed(itemID: film.id, token: confirmed, revision: 12)
        XCTAssertFalse(stops.pending(film.id, readRevision: 12))
    }
}
