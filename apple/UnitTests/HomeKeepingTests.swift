// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import XCTest
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

/// A server for a film and an episode, that keeps the places and the settings it is sent.
private final class PlaceServer: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var places: [String: Int64] = [:]
    nonisolated(unsafe) static var written: [String] = []
    nonisolated(unsafe) static var bodies: [String] = []
    nonisolated(unsafe) static var custom: [String: String] = [:]
    /// Requests that get no answer, by the start of their line.
    nonisolated(unsafe) static var lost: Set<String> = []
    private static let lock = NSLock()

    static func reset() { lock.withLock { places = ["film": 500, "e2": 700]; written = []; bodies = []; custom = [:]; lost = []; finished = false } }
    /// The film was watched to its end after the last read: no place, and a newer date.
    nonisolated(unsafe) static var finished = false
    static func finish() { lock.withLock { places["film"] = 0; finished = true } }
    static func put(_ id: String, _ place: Int64) { lock.withLock { places[id] = place } }
    static func lose(_ lines: Set<String>) { lock.withLock { lost = lines } }
    static var putAway: [String: String] {
        lock.withLock { custom["pictureshow.putAway.v1"].flatMap { try? JSONDecoder().decode([String: String].self, from: Data($0.utf8)) } ?? [:] }
    }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        var data = request.httpBody ?? Data()
        if data.isEmpty, let stream = request.httpBodyStream {
            stream.open(); defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 65_536)
            while case let count = stream.read(&buffer, maxLength: buffer.count), count > 0 { data.append(contentsOf: buffer[..<count]) }
        }
        let path = request.url?.path ?? "", line = "\(request.httpMethod ?? "GET") \(path)"
        let body: String? = Self.lock.withLock {
            guard !Self.lost.contains(where: line.hasPrefix) else { return nil }
            if line.hasPrefix("POST /UserItems/") {
                let id = path.split(separator: "/")[1], sent = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
                Self.places[String(id)] = (sent?["PlaybackPositionTicks"] as? NSNumber)?.int64Value ?? -1
                Self.written.append("\(id) \(Self.places[String(id)]!)"); Self.bodies.append(String(decoding: data, as: UTF8.self))
                return "{}"
            }
            switch line {
            case "GET /Items/film": return Self.film
            case "GET /Items/e2": return Self.episode
            case "GET /Items":
                let asked = URLComponents(url: request.url!, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name.lowercased() == "ids" }?.value
                return #"{"Items":[\#(asked == "film" ? Self.film : Self.episode)],"TotalRecordCount":1}"#
            case "GET /DisplayPreferences/usersettings":
                return String(decoding: try! JSONSerialization.data(withJSONObject: ["Id": "x", "CustomPrefs": Self.custom]), as: UTF8.self)
            case "POST /DisplayPreferences/usersettings":
                let sent = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
                Self.custom = sent?["CustomPrefs"] as? [String: String] ?? [:]
                return ""
            default: return ""
            }
        }
        guard let body else { client?.urlProtocol(self, didFailWithError: URLError(.cannotConnectToHost)); return }
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: body.isEmpty ? 204 : 200, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }

    private static var film: String {
        #"{"Id":"film","Type":"Movie","Name":"Film","RunTimeTicks":9000,"UserData":{"LastPlayedDate":"2026-12-\#(finished ? "23" : "05")T10:00:00Z","Played":\#(finished),"PlaybackPositionTicks":\#(places["film"]!),"PlayCount":2}}"#
    }
    private static var episode: String {
        #"{"Id":"e2","Type":"Episode","Name":"Two","SeriesId":"show","SeriesName":"Show","ParentIndexNumber":1,"IndexNumber":2,"RunTimeTicks":9000,"UserData":{"LastPlayedDate":"2026-12-06T10:00:00Z","PlaybackPositionTicks":\#(places["e2"]!)}}"#
    }
}

private final class NoKeychain: KeychainBackend {
    var stored: Data?
    func read(service: String) -> (Data?, OSStatus) { (stored, stored == nil ? errSecItemNotFound : errSecSuccess) }
    func write(_ data: Data, service: String) -> OSStatus { stored = data; return errSecSuccess }
    func delete(service: String) { stored = nil }
}

/// What leaves Continue watching and comes back (HOME-32), what the account keeps of it, and the Home a device keeps for each
/// viewer (HOME-31). None of it shows on screen when it goes wrong.
@MainActor final class HomeKeepingTests: XCTestCase {
    private static let server = Server(url: URL(string: "https://192.0.2.1")!, id: "srv")
    private let viewer = Account(server: server, userId: "aaaa456789abcdef0123456789abcdef", username: "v", accessToken: "secret-token-v", deviceID: "dev-home")
    private let other = Account(server: server, userId: "bbbb456789abcdef0123456789abcdef", username: "w", accessToken: "secret-token-w", deviceID: "dev-home")
    private let film = MediaItem(id: "film", name: "Film", type: "Movie"), episode = MediaItem(id: "e2", name: "Two", type: "Episode")
    private var folder: URL!

    override func setUp() {
        super.setUp()
        PlaceServer.reset()
        folder = FileManager.default.temporaryDirectory.appending(path: "home-\(UUID().uuidString)", directoryHint: .isDirectory)
        for key in ["home-layouts.v1", "home-layouts.pending.v1", "home-layouts.base.v1"] { UserDefaults.standard.removeObject(forKey: key) }
    }

    private func app() throws -> AppModel {
        let suite = "app.pictureshow.tests.\(UUID().uuidString)"
        let store = AccountStore(service: suite, fileURL: FileManager.default.temporaryDirectory.appending(path: "accounts-\(UUID().uuidString).json"),
                                 keychain: NoKeychain(), defaults: UserDefaults(suiteName: suite)!, isSimulator: true)
        try store.save(AccountSnapshot(servers: [Self.server], accounts: [viewer, other], selected: viewer.key))
        let app = AppModel(store: store, keptHomes: KeptHomes(directory: folder))
        app.socket.stop()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [PlaceServer.self]
        for account in [viewer, other] { app.useClient(JellyfinClient(deviceID: "dev-home", session: URLSession(configuration: configuration)), for: account) }
        return app
    }

    // MARK: Continue watching

    func testAFilmLosesOnlyItsPlaceAndGetsItBack() async throws {
        let app = try app()
        let out = await app.takeOutOfWatching(film)
        XCTAssertTrue(out)
        XCTAssertEqual(PlaceServer.written, ["film 0"])
        XCTAssertEqual(PlaceServer.bodies, [#"{"PlaybackPositionTicks":0}"#], "Neither watched, the count nor the favorite is touched")
        XCTAssertTrue(app.homeLayout.putAway.isEmpty)
        let back = await app.putBackInWatching(film)
        XCTAssertTrue(back)
        XCTAssertEqual(PlaceServer.written.last, "film 500")
        XCTAssertFalse(app.isTakenOut(film))
    }

    func testANewerPlaceFromAnotherDeviceStays() async throws {
        let app = try app()
        await app.takeOutOfWatching(film)
        PlaceServer.put("film", 2_000)
        await app.putBackInWatching(film)
        XCTAssertEqual(PlaceServer.written, ["film 0"], "The old place isn't written over the newer one")
        XCTAssertFalse(app.isTakenOut(film))
    }

    func testAFilmWatchedToItsEndSinceStaysFinished() async throws {
        let app = try app()
        await app.takeOutOfWatching(film)
        PlaceServer.finish()
        let back = await app.putBackInWatching(film)
        XCTAssertTrue(back)
        XCTAssertEqual(PlaceServer.written, ["film 0"], "Its old place would make a watched film unfinished again")
        XCTAssertFalse(app.isTakenOut(film))
    }

    /// Each sign of a viewing on its own; the server writing the same date another way isn't one.
    func testWhatCountsAsWatchedSinceARemoval() {
        func film(_ place: Int64, played: Bool = false, count: Int = 2, date: String? = "2026-12-05T10:00:00Z") -> MediaItem {
            var item = MediaItem(id: "film", name: "Film", type: "Movie")
            item.userData.playbackPositionTicks = place; item.userData.played = played; item.userData.playCount = count; item.userData.lastPlayedDate = date
            return item
        }
        func back(_ now: MediaItem) -> Int64? { WatchingRemoval.placeToPutBack(before: film(500), now: now) }
        XCTAssertEqual(back(film(0)), 500)
        XCTAssertEqual(back(film(0, date: "2026-12-05T10:00:00.0000000Z")), 500)
        XCTAssertEqual(back(film(0, date: nil)), 500)
        XCTAssertNil(back(film(700)))
        XCTAssertNil(back(film(0, played: true)))
        XCTAssertNil(back(film(0, count: 3)))
        XCTAssertNil(back(film(0, date: "2026-12-05T10:00:01Z")))
    }

    /// Home still holds the card as it was read before the removal: it counts as out, until the title is watched again.
    func testACardReadBeforeTheRemovalIsOutAtOnce() async throws {
        let app = try app()
        var card = film
        card.userData.playbackPositionTicks = 500; card.userData.lastPlayedDate = "2026-12-05T10:00:00Z"; card.userData.playCount = 2
        XCTAssertFalse(app.isTakenOut(card))
        await app.takeOutOfWatching(card)
        XCTAssertTrue(app.isTakenOut(card))
        card.userData.playbackPositionTicks = 900; card.userData.lastPlayedDate = "2026-12-23T10:00:00Z"
        XCTAssertFalse(app.isTakenOut(card), "Started again: back in the row, and it can be taken out again")
    }

    func testNothingIsPutBackWhileTheServerCannotSayWhereTheTitleStands() async throws {
        let app = try app()
        await app.takeOutOfWatching(film)
        PlaceServer.lose(["GET /Items/film"])
        let back = await app.putBackInWatching(film)
        XCTAssertFalse(back)
        XCTAssertEqual(PlaceServer.written, ["film 0"])
        XCTAssertTrue(app.isTakenOut(film), "It can still be put back")
    }

    func testAnotherViewerIsNotGivenThisOnesPlace() async throws {
        let app = try app()
        await app.takeOutOfWatching(film)
        app.choose(other)
        XCTAssertFalse(app.isTakenOut(film))
        let back = await app.putBackInWatching(film)
        XCTAssertFalse(back)
        XCTAssertEqual(PlaceServer.written, ["film 0"])
    }

    func testAnEpisodeTakesItsShowOutAndBringsItBack() async throws {
        let app = try app()
        await app.takeOutOfWatching(episode)
        XCTAssertEqual(PlaceServer.putAway, ["show": "2026-12-06T10:00:00Z"], "The account keeps it, for every device")
        XCTAssertEqual(PlaceServer.written, ["e2 0"])
        XCTAssertEqual(app.watchingNote?.text, "Removed from Continue watching. Show comes back when you watch it again.")
        await app.putBackInWatching(episode)
        XCTAssertEqual(PlaceServer.putAway, [:])
        XCTAssertEqual(PlaceServer.written.last, "e2 700")
    }

    func testNothingChangesWhenTheShowCannotBeKeptOut() async throws {
        let app = try app()
        PlaceServer.lose(["POST /DisplayPreferences"])
        let out = await app.takeOutOfWatching(episode)
        XCTAssertFalse(out)
        XCTAssertTrue(PlaceServer.written.isEmpty)
        XCTAssertFalse(app.isTakenOut(episode))
        XCTAssertTrue(app.homeLayout.putAway.isEmpty)
    }

    func testNothingChangesWhenTheServerCannotSayWhenTheShowWasWatched() async throws {
        let app = try app()
        PlaceServer.lose(["GET /Items"])
        PlaceServer.put("e2", 700)
        let out = await app.takeOutOfWatching(episode)
        XCTAssertFalse(out)
        XCTAssertTrue(PlaceServer.written.isEmpty); XCTAssertTrue(PlaceServer.putAway.isEmpty)
    }

    func testTheShowComesBackWhenItsPlaceCouldNotBeForgotten() async throws {
        let app = try app()
        PlaceServer.lose(["POST /UserItems"])
        let out = await app.takeOutOfWatching(episode)
        XCTAssertFalse(out)
        XCTAssertEqual(PlaceServer.putAway, [:])
        XCTAssertFalse(app.isTakenOut(episode))
    }

    // MARK: What the account keeps

    /// A row turned on, a show put away here and one put away on another device meanwhile: all three are there afterwards.
    func testTheAccountKeepsOptionalRowsAndEveryShowPutAway() async throws {
        let app = try app()
        await app.loadHomeLayout(account: viewer, client: app.client(for: viewer))
        PlaceServer.custom = ["pictureshow.home.v1": "{}", "pictureshow.putAway.v1": #"{"elsewhere":"2026-12-01T00:00:00Z"}"#]
        await app.editHomeLayout { $0.optionalRows = ["because"]; $0.putAway["show"] = "2026-12-06T10:00:00Z" }
        XCTAssertEqual(PlaceServer.putAway, ["elsewhere": "2026-12-01T00:00:00Z", "show": "2026-12-06T10:00:00Z"])
        XCTAssertTrue(PlaceServer.custom["pictureshow.home.v1"]?.contains("because") == true)
        XCTAssertFalse(PlaceServer.custom["pictureshow.home.v1"]?.contains("elsewhere") == true, "An app that doesn't know the shows can't lose them")
    }

    /// A playlist put back in its own order: the sort it had doesn't return from the server at the next read.
    func testAPlaylistBackInItsOwnOrderStaysThere() async throws {
        let app = try app()
        PlaceServer.custom = ["pictureshow.home.v1": #"{"libraries":{"list":{"sortBy":"Name"},"films":{"sortBy":"DateCreated","size":"large"}}}"#]
        await app.loadHomeLayout(account: viewer, client: app.client(for: viewer))
        XCTAssertEqual(app.homeLayout.libraries["list"]?.sortBy, "Name")
        await app.editHomeLayout { $0.libraries["list"] = nil }
        await app.loadHomeLayout(account: viewer, client: app.client(for: viewer))
        XCTAssertNil(app.homeLayout.libraries["list"])
        XCTAssertEqual(app.homeLayout.libraries["films"]?.sortBy, "DateCreated")
        XCTAssertTrue(PlaceServer.custom["pictureshow.home.v1"]?.contains("large") == true, "Another library keeps what this version doesn't know")
    }

    // MARK: The Home this device keeps

    private func content(_ name: String) -> HomeContent {
        HomeContent(rows: [HomeRow(id: "resume", title: "Continue watching", items: [MediaItem(id: name, name: name, type: "Movie")], wide: true),
                           HomeRow(id: "libraries", title: "Libraries", items: [MediaItem(id: "l", name: "Films", type: "CollectionFolder")], library: true)], warnings: [])
    }
    private func files() -> [URL] { (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [] }
    private func wait(_ done: () -> Bool) async { for _ in 0..<100 where !done() { try? await Task.sleep(for: .milliseconds(20)) } }

    func testEachViewerOpensOnTheirOwnHomeAndSignOutDeletesIt() async throws {
        let app = try app()
        app.keepHome(content("Mine"), layout: .init(), for: viewer)
        app.keepHome(content("Theirs"), layout: .init(), for: other)
        await wait { files().count == 2 }
        let mine = await app.readKeptHome(viewer), theirs = await app.readKeptHome(other)
        XCTAssertEqual(mine?.rows.first?.items.map(\.name), ["Mine"]); XCTAssertEqual(theirs?.rows.first?.items.map(\.name), ["Theirs"])
        for file in files() {
            XCTAssertFalse(String(decoding: try Data(contentsOf: file), as: UTF8.self).contains("secret-token"))
            XCTAssertFalse(file.lastPathComponent.contains("srv"))
        }
        app.signOut(viewer)
        // A read that was still on its way when the viewer left keeps nothing.
        app.keepHome(content("Late"), layout: .init(), for: viewer)
        _ = await app.readKeptHome(viewer)
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertEqual(files().count, 1)
        let gone = await app.readKeptHome(viewer), stays = await app.readKeptHome(other)
        XCTAssertNil(gone); XCTAssertNotNil(stays)
    }

    func testAHomeMissingAReadIsNotKept() async throws {
        let app = try app()
        let whole = content("Mine")
        app.keepHome(HomeContent(rows: whole.rows, warnings: [], unavailable: ["nextup"]), layout: .init(), for: viewer)
        _ = await app.readKeptHome(viewer)
        try await Task.sleep(for: .milliseconds(100))
        XCTAssertTrue(files().isEmpty)
    }

    // MARK: A list being played

    func testAListGoesOnFromTheTitleTheViewerPicked() {
        let titles = ["a", "b", "a", "c"].map { MediaItem(id: $0, name: $0, type: "Movie") }
        let list = PlayingList(titles, name: "List")
        XCTAssertEqual(list.after("a")?.id, "b"); XCTAssertEqual(list.after("b")?.id, "a")
        XCTAssertEqual(list.after("a")?.id, "c", "The second time round it is the second one"); XCTAssertNil(list.after("c"))
        list.choose(0)
        XCTAssertEqual(list.after("a")?.id, "b"); XCTAssertEqual(list.current, 0)
    }
}
