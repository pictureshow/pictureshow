// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import PictureshowCore
import XCTest
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

/// A server for one film with two versions, that keeps what it is sent.
private final class FilmServer: URLProtocol, @unchecked Sendable {
    struct Request { let line: String; let body: [String: Any] }
    nonisolated(unsafe) static var item = ""
    nonisolated(unsafe) static var version: String?
    /// How many openings the server still refuses.
    nonisolated(unsafe) static var refusals = 0
    /// How long the server takes over a start report, and the reports it has answered, in order.
    nonisolated(unsafe) static var startDelay = 0.0
    /// The account's own settings on the server.
    nonisolated(unsafe) static var settings = "{}"
    /// Nobody answers.
    nonisolated(unsafe) static var away = false
    /// The film plays as it is, at this rate; otherwise the server converts it.
    nonisolated(unsafe) static var plain = false
    nonisolated(unsafe) static var rate = 3_000_000
    /// How many reports get no answer.
    nonisolated(unsafe) static var lost = 0
    nonisolated(unsafe) private(set) static var answered: [String] = []
    nonisolated(unsafe) private static var seen: [Request] = []
    /// Which test is asking. A player that is closed as its test ends still sends its last word, into the next one.
    nonisolated(unsafe) private(set) static var run = 0
    private static let lock = NSLock()

    static func reset(item: String, version: String?) { lock.lock(); run += 1; self.item = item; self.version = version; refusals = 0; startDelay = 0; lost = 0; away = false; plain = false; rate = 3_000_000; answered = []; seen = []; lock.unlock() }
    static func bodies(_ line: String) -> [[String: Any]] { lock.lock(); defer { lock.unlock() }; return seen.filter { $0.line == line }.map(\.body) }

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        let line = "\(request.httpMethod ?? "GET") \(request.url?.path ?? "")"
        var data = request.httpBody ?? Data()
        if data.isEmpty, let stream = request.httpBodyStream {
            stream.open()
            var buffer = [UInt8](repeating: 0, count: 65_536)
            while case let count = stream.read(&buffer, maxLength: buffer.count), count > 0 { data.append(contentsOf: buffer[..<count]) }
            stream.close()
        }
        Self.lock.lock()
        if let run = request.value(forHTTPHeaderField: "X-Run"), run != String(Self.run) { Self.lock.unlock(); return answer(204, "") }
        Self.seen.append(Request(line: line, body: (try? JSONSerialization.jsonObject(with: data) as? [String: Any]) ?? [:]))
        let film = Self.item, version = Self.version
        let refused = line == "POST /Items/film/PlaybackInfo" && Self.refusals > 0
        if refused { Self.refusals -= 1 }
        let away = Self.away
        Self.lock.unlock()
        if away { client?.urlProtocol(self, didFailWithError: URLError(.cannotConnectToHost)); return }
        switch line {
        case "GET /Items/film": answer(200, film)
        case "GET /Items":
            let page = request.url?.query?.contains("ids=second") == true ? version : film
            answer(page == nil ? 500 : 200, #"{"Items":[\#(page ?? "")],"TotalRecordCount":1}"#)
        case "GET /Items/second": answer(version == nil ? 500 : 200, version ?? "")
        case "POST /Items/film/PlaybackInfo" where refused: answer(500, "")
        case "POST /Items/film/PlaybackInfo":
            let asked = try? JSONSerialization.jsonObject(with: data) as? [String: Any]
            let file = asked?["MediaSourceId"] as? String ?? "film"
            let plays = Self.plain && asked?["EnableDirectPlay"] as? Bool != false
            answer(200, #"{"PlaySessionId":"play","MediaSources":[\#(plays ? ViewerPicksTests.plainFile(file, rate: Self.rate) : ViewerPicksTests.file(file, ready: true))]}"#)
        case "GET /DisplayPreferences/usersettings": answer(200, Self.settings)
        case "POST /DisplayPreferences/usersettings":
            Self.settings = String(decoding: data, as: UTF8.self)
            DispatchQueue.global().asyncAfter(deadline: .now() + 0.2) { [self] in answer(204, "") }
        case "POST /Sessions/Playing": reported(line, after: Self.startDelay)
        case "POST /Sessions/Playing/Progress", "POST /Sessions/Playing/Stopped": reported(line, after: 0)
        default: line.hasPrefix("GET /MediaSegments/") ? answer(200, #"{"Items":[]}"#) : answer(204, "")
        }
    }
    private func reported(_ line: String, after delay: Double) {
        let run = Self.run
        DispatchQueue.global().asyncAfter(deadline: .now() + delay) { [self] in
            Self.lock.lock()
            // The last test's late answers aren't this one's.
            let gone = run == Self.run && Self.lost > 0
            if gone { Self.lost -= 1 } else if run == Self.run { Self.answered.append(line) }
            Self.lock.unlock()
            if gone { client?.urlProtocol(self, didFailWithError: URLError(.networkConnectionLost)) } else { answer(204, "") }
        }
    }
    private func answer(_ status: Int, _ body: String) {
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data(body.utf8))
        client?.urlProtocolDidFinishLoading(self)
    }
}

/// What the server is told about the viewer's tracks, where a film with several versions starts, and what is kept of a
/// track changed while watching. None of it shows on screen when it is wrong.
@MainActor final class ViewerPicksTests: XCTestCase {
    private final class MemoryKeychain: KeychainBackend {
        var stored: Data?
        func read(service: String) -> (Data?, OSStatus) { (stored, stored == nil ? errSecItemNotFound : errSecSuccess) }
        func write(_ data: Data, service: String) -> OSStatus { stored = data; return errSecSuccess }
        func delete(service: String) { stored = nil }
    }

    /// An address for documentation, where nobody answers: the player waits, and doesn't fail in the middle of a test as it
    /// would at once for a name that doesn't exist.
    private let account = Account(server: Server(url: URL(string: "https://192.0.2.1")!, id: "srv"), userId: "0123456789abcdef0123456789abcdef",
                                  username: "v", accessToken: "t", deviceID: "dev-picks")
    private static let minute: Int64 = 600_000_000

    nonisolated static func file(_ id: String, ready: Bool = false) -> String {
        let stream = ready ? #","SupportsDirectPlay":false,"SupportsDirectStream":false,"TranscodingUrl":"/videos/film/master.m3u8?PlaySessionId=play","TranscodingSubProtocol":"hls","TranscodingContainer":"ts""# : ""
        return #"{"Id":"\#(id)","Name":"\#(id)","DefaultAudioStreamIndex":1,"DefaultSubtitleStreamIndex":3\#(stream),"MediaStreams":[{"Index":0,"Type":"Video","Codec":"h264"},{"Index":1,"Type":"Audio","Codec":"aac","Language":"eng"},{"Index":2,"Type":"Audio","Codec":"aac","Language":"fre"},{"Index":3,"Type":"Subtitle","Codec":"subrip","Language":"eng","IsExternal":true,"IsTextSubtitleStream":true}]}"#
    }
    nonisolated static func plainFile(_ id: String, rate: Int) -> String {
        #"{"Id":"\#(id)","Name":"\#(id)","Container":"mp4","Bitrate":\#(rate),"SupportsDirectPlay":true,"SupportsDirectStream":true,"DefaultAudioStreamIndex":1,"MediaStreams":[{"Index":0,"Type":"Video","Codec":"h264"},{"Index":1,"Type":"Audio","Codec":"aac","Language":"eng"}]}"#
    }
    private static func film(place: Int64, watched: String, files: [String]) -> String {
        #"{"Id":"film","Name":"A Film","Type":"Movie","RunTimeTicks":72000000000,"UserData":{"PlaybackPositionTicks":\#(place),"LastPlayedDate":"\#(watched)"},"MediaSources":[\#(files.joined(separator: ","))]}"#
    }

    private func app() throws -> AppModel {
        let suite = "app.pictureshow.tests.\(UUID().uuidString)"
        let store = AccountStore(service: suite, fileURL: FileManager.default.temporaryDirectory.appendingPathComponent("accounts-\(UUID().uuidString).json"),
                                 keychain: MemoryKeychain(), defaults: UserDefaults(suiteName: suite)!, isSimulator: true)
        try store.save(AccountSnapshot(servers: [account.server], accounts: [account], selected: account.key))
        let app = AppModel(store: store)
        app.socket.stop()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [FilmServer.self]
        configuration.httpAdditionalHeaders = ["X-Run": String(FilmServer.run)]
        app.useClient(JellyfinClient(deviceID: "dev-picks", session: URLSession(configuration: configuration)), for: account)
        return app
    }
    private func open(_ app: AppModel, page: Int64 = 0) async -> PlaybackController {
        var item = MediaItem(id: "film", name: "A Film", type: "Movie", runTimeTicks: 72_000_000_000)
        item.userData.playbackPositionTicks = page
        let controller = PlaybackController(app: app, request: PlayerRequest(account: account, item: item, fromStart: false))
        await controller.start()
        return controller
    }
    /// Its clock moves for a third of a second.
    private func play(_ controller: PlaybackController, from seconds: Double = 0) {
        for step in 0...3 { controller.looked(at: seconds + Double(step) * 0.1, playing: true) }
    }
    /// The player says the stream broke off, as it does for a converted film.
    private func lose(_ controller: PlaybackController, _ problem: Error? = nil) {
        guard let stream = controller.player.currentItem else { return XCTFail("nothing plays") }
        NotificationCenter.default.post(name: AVPlayerItem.failedToPlayToEndTimeNotification, object: stream,
                                        userInfo: problem.map { [AVPlayerItemFailedToPlayToEndTimeErrorKey: $0] })
    }
    private func wait(_ ready: () -> Bool) async { for _ in 0..<300 where !ready() { try? await Task.sleep(for: .milliseconds(10)) } }

    /// Subtitle files are asked for outside the app's own client; the fake server has none.
    override func setUp() async throws { PlayChoiceStore.save(account, "film", nil); URLProtocol.registerClass(FilmServer.self) }
    override func tearDown() async throws { PlayChoiceStore.save(account, "film", nil); URLProtocol.unregisterClass(FilmServer.self); PlaybackController.reconnectSecond = 1 }

    /// PLAY-20: a track that came from a default is played, never reported as picked. Picking that same track is a choice.
    func testTheServerHearsOnlyOfTracksTheViewerChose() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let controller = await open(try app())
        defer { controller.close() }
        play(controller)
        await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
        let start = try XCTUnwrap(FilmServer.bodies("POST /Sessions/Playing").first)
        XCTAssertNil(start["AudioStreamIndex"]); XCTAssertNil(start["SubtitleStreamIndex"])
        XCTAssertEqual(controller.selectedAudio, 1)

        let before = FilmServer.bodies("POST /Sessions/Playing/Progress").count
        controller.selectAudio(1)
        await wait { FilmServer.bodies("POST /Sessions/Playing/Progress").count > before }
        let report = try XCTUnwrap(FilmServer.bodies("POST /Sessions/Playing/Progress").last)
        XCTAssertEqual(report["AudioStreamIndex"] as? Int, 1)
        XCTAssertNil(report["SubtitleStreamIndex"], "one pick isn't both")
        XCTAssertEqual(FilmServer.bodies("POST /Items/film/PlaybackInfo").count, 1, "the film isn't opened again for a track that plays")
    }

    /// PLAY-65: only the row that was changed on the page is the viewer's.
    func testARowPickedOnThePageIsReportedAlone() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let source = try JSONDecoder().decode(MediaSource.self, from: Data(Self.file("film").utf8))
        PlayChoiceStore.save(account, "film", PlayChoices.onAudio(PlayChoices.of(source, audio: 1, subtitle: 3), source, 2))
        let controller = await open(try app())
        defer { controller.close() }
        play(controller)
        await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
        let start = try XCTUnwrap(FilmServer.bodies("POST /Sessions/Playing").first)
        XCTAssertEqual(start["AudioStreamIndex"] as? Int, 2)
        XCTAssertNil(start["SubtitleStreamIndex"])
    }

    /// The page shows the place of the version that will play; the film starts there, picked or not, and also when that
    /// version's own place can't be read a second time.
    func testAFilmStartsWhereItsPageSaid() async throws {
        let film = Self.film(place: 40 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("second"), Self.file("film")])
        let second = #"{"Id":"second","Name":"A Film","Type":"Movie","UserData":{"PlaybackPositionTicks":\#(12 * Self.minute),"LastPlayedDate":"2026-01-02T00:00:00Z"}}"#
        for version in [second, nil] {
            FilmServer.reset(item: film, version: version)
            let controller = await open(try app(), page: 12 * Self.minute)
            let asked = try XCTUnwrap(FilmServer.bodies("POST /Items/film/PlaybackInfo").first)
            XCTAssertEqual(asked["MediaSourceId"] as? String, "second")
            XCTAssertEqual((asked["StartTimeTicks"] as? NSNumber)?.int64Value, 12 * Self.minute, version == nil ? "place unread" : "place read")
            controller.close()
        }
    }

    /// Back while a resumed film is still opening, and an opening that failed: neither may take the viewer's place away.
    func testAFilmThatNeverOpenedKeepsItsPlace() async throws {
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        FilmServer.refusals = 1
        let controller = await open(try app(), page: 12 * Self.minute)
        XCTAssertNotNil(controller.error)
        controller.retry()
        await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
        let asked = try XCTUnwrap(FilmServer.bodies("POST /Items/film/PlaybackInfo").last)
        XCTAssertEqual((asked["StartTimeTicks"] as? NSNumber)?.int64Value, 12 * Self.minute, "Try again starts where the film was")
        controller.close()
        await wait { !FilmServer.bodies("DELETE /Videos/ActiveEncodings").isEmpty }
        XCTAssertFalse(FilmServer.bodies("DELETE /Videos/ActiveEncodings").isEmpty, "the server is told to stop converting all the same")
        XCTAssertTrue(FilmServer.bodies("POST /Sessions/Playing").isEmpty, "a start alone takes the tick off a watched film")
        // An opening that failed is said to have failed, and the server keeps the place it has.
        for stop in FilmServer.bodies("POST /Sessions/Playing/Stopped") { XCTAssertEqual(stop["Failed"] as? Bool, true) }
    }

    /// Stopped while the server was away: the next start goes on from there, not from the older place the server kept.
    func testAPlaceTheServerNeverGotIsNotLost() async throws {
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        let app = try app()
        let first = await open(app)
        play(first)
        await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
        FilmServer.away = true
        first.close()
        await app.stops.settled(account)
        FilmServer.away = false
        FilmServer.item = Self.film(place: 3 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")])
        let second = await open(app, page: 3 * Self.minute)
        defer { second.close() }
        let asked = try XCTUnwrap(FilmServer.bodies("POST /Items/film/PlaybackInfo").last)
        XCTAssertEqual((asked["StartTimeTicks"] as? NSNumber)?.int64Value, 12 * Self.minute)
    }

    /// The same for an episode another one runs into, or that is picked in the player.
    func testTheNextEpisodeGoesOnFromAPlaceTheServerNeverGot() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]),
                         version: #"{"Id":"second","Name":"Two","Type":"Episode","UserData":{"PlaybackPositionTicks":\#(3 * Self.minute),"LastPlayedDate":"2026-01-01T00:00:00Z"},"MediaSources":[\#(Self.file("second"))]}"#)
        let app = try app()
        let stop = UnsentStop(accountKey: account.key, itemID: "second", sourceID: nil, reportedTicks: 12 * Self.minute, placeTicks: 12 * Self.minute)
        app.stops.sent(stop); app.stops.answered(stop, taken: false)
        let controller = await open(app)
        defer { controller.close() }
        controller.playNext(MediaItem(id: "second", name: "Two", type: "Episode"))
        await wait { !FilmServer.bodies("POST /Items/second/PlaybackInfo").isEmpty }
        let asked = try XCTUnwrap(FilmServer.bodies("POST /Items/second/PlaybackInfo").first)
        XCTAssertEqual((asked["StartTimeTicks"] as? NSNumber)?.int64Value, 12 * Self.minute)
    }

    /// A film that is under way when the app is closed goes on from the last place, unless the server has a later one.
    func testThePlaceOfAFilmUnderWayIsHeldUntilTheServerHasIt() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let app = try app(), film = MediaItem(id: "film", name: "A Film", type: "Movie")
        app.stops.held(UnsentStop(accountKey: account.key, itemID: "film", sourceID: nil, reportedTicks: 9, placeTicks: 9))
        XCTAssertEqual(app.stops.place(account, film), 9)
        app.stops.reported(account, itemID: "film", at: Date(timeIntervalSinceNow: -5))
        XCTAssertEqual(app.stops.place(account, film), 9, "the answer to an older report")
        app.stops.reported(account, itemID: "film", at: Date())
        XCTAssertNil(app.stops.place(account, film))
    }

    /// Who and what settles a kept place: this viewer's own change to the title's watch state, or to its season's or show's.
    func testOnlyAWatchChangeOfTheSameViewerSettlesAKeptPlace() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let other = Account(server: account.server, userId: "fedcba9876543210fedcba9876543210", username: "w", accessToken: "t", deviceID: "dev-other")
        let film = MediaItem(id: "film", name: "A Film", type: "Movie")
        for (changed, by, watched, stays) in [("film", account, false, true), ("film", other, true, true), ("film", account, true, false),
                                              ("season", account, true, false), ("another", account, true, true)] {
            let app = try app()
            let stop = UnsentStop(accountKey: account.key, itemID: "film", sourceID: nil, reportedTicks: 9, placeTicks: 9, parents: ["season", "show"])
            app.stops.sent(stop); app.stops.answered(stop, taken: false)
            app.viewerChanged(itemID: changed, account: by, watched: watched)
            XCTAssertEqual(app.stops.place(account, film) != nil, stays, "\(changed) by \(by.username), watched \(watched)")
        }
    }

    /// PLAY-20: from the moment the film plays its place is the viewer's, and leaving says it.
    func testAFilmThatPlayedReportsWhereItStopped() async throws {
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        let controller = await open(try app(), page: 12 * Self.minute)
        play(controller)
        await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
        controller.close()
        await wait { FilmServer.bodies("POST /Sessions/Playing/Stopped").contains { $0["Failed"] as? Bool != true } }
        let stop = try XCTUnwrap(FilmServer.bodies("POST /Sessions/Playing/Stopped").first { $0["Failed"] as? Bool != true })
        XCTAssertEqual((stop["PositionTicks"] as? NSNumber)?.int64Value, 12 * Self.minute)
    }

    /// A stop that overtakes a slow start would leave the server thinking the film still plays.
    func testTheStopWaitsForTheStart() async throws {
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        FilmServer.startDelay = 0.6
        let controller = await open(try app(), page: 12 * Self.minute)
        play(controller)
        controller.close()
        await wait { FilmServer.answered.count == 2 }
        XCTAssertEqual(FilmServer.answered, ["POST /Sessions/Playing", "POST /Sessions/Playing/Stopped"])
    }

    /// Opened paused by a group, or sent away while it loaded: ready, and nothing was ever shown.
    func testAFilmThatIsReadyButNeverMovedReportsNothing() async throws {
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        let controller = await open(try app(), page: 12 * Self.minute)
        controller.arrived(at: 12 * 60, landed: false)
        for _ in 0..<8 { controller.looked(at: 720, playing: false) }
        for _ in 0..<8 { controller.looked(at: 720, playing: true) }
        controller.close()
        await wait { !FilmServer.bodies("DELETE /Videos/ActiveEncodings").isEmpty }
        XCTAssertTrue(FilmServer.bodies("POST /Sessions/Playing").isEmpty)
        for stop in FilmServer.bodies("POST /Sessions/Playing/Stopped") { XCTAssertEqual(stop["Failed"] as? Bool, true) }
    }

    /// A Wi-Fi blip: the film goes on without a word, the next report says where it is, and a lost stop is said again.
    func testLostReportsNeverStopTheFilm() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let controller = await open(try app())
        FilmServer.lost = 2
        play(controller)
        controller.selectSubtitle(-1)
        await wait { FilmServer.bodies("POST /Sessions/Playing/Progress").count == 1 }
        XCTAssertNil(controller.error)
        controller.selectSubtitle(-1)
        await wait { FilmServer.answered.contains("POST /Sessions/Playing/Progress") }
        XCTAssertNil(controller.error)
        FilmServer.lost = 1
        controller.close()
        await wait { FilmServer.answered.contains("POST /Sessions/Playing/Stopped") }
        XCTAssertEqual(FilmServer.bodies("POST /Sessions/Playing/Stopped").filter { $0["Failed"] as? Bool != true }.count, 2)
    }

    /// The system player's own bar can take over the seek to a resume's place. The film plays, so it is reported.
    func testAFilmTheViewerScrubsWhileItOpensIsReported() async throws {
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        let controller = await open(try app(), page: 12 * Self.minute)
        defer { controller.close() }
        controller.arrived(at: 12 * 60, landed: false)
        play(controller, from: 1_000)
        await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
        XCTAssertEqual(FilmServer.bodies("POST /Sessions/Playing").count, 1)
    }

    /// A file cut off before the place a resume asks for ends at once. That isn't a film watched to its end.
    func testAStreamThatEndsBeforeItPlayedIsNotAWatchedFilm() async throws {
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        let app = try app()
        let controller = await open(app, page: 12 * Self.minute)
        app.player = PlayerRequest(account: account, item: controller.item, fromStart: false)
        controller.reachedEnd(current: true)
        XCTAssertNotNil(controller.error, "the viewer is told instead of being sent back as if it had finished")
        XCTAssertNotNil(app.player)
        XCTAssertEqual(controller.place, 12 * 60, "Try again and From start still know the place")
        controller.close()
        await wait { !FilmServer.bodies("DELETE /Videos/ActiveEncodings").isEmpty }
        for stop in FilmServer.bodies("POST /Sessions/Playing/Stopped") { XCTAssertEqual(stop["Failed"] as? Bool, true) }
    }

    /// PLAY-02: the wait is said after ten seconds and ended after 45 in which nothing arrived.
    func testASlowServerIsWaitedForAndASilentOneIsNot() {
        var silent = StallWatch()
        XCTAssertEqual((1...45).map { _ in silent.step(waiting: true, arrived: 0) }, Array(repeating: .quiet, count: 9) + Array(repeating: .silent, count: 35) + [.stop])
        var slow = StallWatch()
        let steps = (1...200).map { slow.step(waiting: true, arrived: Double($0 / 40)) }
        XCTAssertFalse(steps.contains(.stop)); XCTAssertEqual(steps[30], .silent); XCTAssertEqual(steps.last, .still)
        XCTAssertEqual(slow.step(waiting: false, arrived: 5), .quiet)
        XCTAssertEqual(slow.step(waiting: true, arrived: 5), .quiet, "a new wait counts from nothing")
    }

    /// A track changed while watching becomes the title's choice only once it has played, and only for a title that has one.
    func testAPickIsKeptOnceItHasPlayed() throws {
        let source = try JSONDecoder().decode(MediaSource.self, from: Data(Self.file("film").utf8))
        let saved = PlayChoices.onSubtitle(PlayChoices.of(source, audio: 1, subtitle: 3), source, -1)
        var picks = ViewerPicks(saved)
        picks.pick(.audio, at: 100, reopens: true, current: 3)
        XCTAssertNil(picks.settled(at: 100, leaving: true, source: source, audio: 2, subtitle: -1, arrived: true), "its stream never opened")
        picks.opened(at: 100)
        XCTAssertNil(picks.settled(at: 100.4, source: source, audio: 2, subtitle: -1, arrived: true))
        let kept = try XCTUnwrap(picks.settled(at: 101.2, source: source, audio: 2, subtitle: -1, arrived: true))
        XCTAssertEqual(kept.audio, 2); XCTAssertEqual(kept.subtitle, -1)
        XCTAssertTrue(kept.audioPicked && kept.subtitlePicked); XCTAssertFalse(kept.versionPicked)
        XCTAssertNil(picks.settled(at: 110, source: source, audio: 2, subtitle: -1, arrived: true), "saved once")

        // A downloaded subtitle wins over the older choice, also when the viewer leaves at once.
        picks.pick(.subtitle, at: 120, reopens: true, current: 3); picks.opened(at: 120)
        XCTAssertEqual(picks.settled(at: 120.2, leaving: true, source: source, audio: 2, subtitle: 3, arrived: true)?.subtitle, 3)

        var failing = ViewerPicks(PlayChoices.of(source, audio: 1, subtitle: 3, versionPicked: true))
        failing.pick(.audio, at: 5, reopens: true, current: 3); failing.failed()
        XCTAssertFalse(failing.audio, "a track that can't open isn't the viewer's")
        XCTAssertNil(failing.settled(at: 60, leaving: true, source: source, audio: 2, subtitle: 3, arrived: true))

        var plain = ViewerPicks()
        plain.pick(.audio, at: 5, reopens: false, current: 3)
        XCTAssertNil(plain.settled(at: 60, source: source, audio: 1, subtitle: 3, arrived: true), "nothing was picked on its page")
        XCTAssertTrue(plain.audio)
    }

    /// A subtitle whose file never comes plays like none at all: the sound picked with it is kept, beside the one before.
    func testASubtitleThatNeverArrivesIsNotKept() throws {
        let source = try JSONDecoder().decode(MediaSource.self, from: Data(Self.file("film").utf8))
        let saved = PlayChoices.of(source, audio: 1, subtitle: -1, versionPicked: true)
        var picks = ViewerPicks(saved)
        picks.pick(.subtitle, at: 100, reopens: false, current: -1)
        XCTAssertNil(picks.settled(at: 130, source: source, audio: 1, subtitle: 3, arrived: false))
        picks.pick(.audio, at: 130, reopens: false, current: 3)
        let kept = try XCTUnwrap(picks.settled(at: 132, source: source, audio: 2, subtitle: 3, arrived: false))
        XCTAssertEqual(kept.audio, 2); XCTAssertEqual(kept.subtitle, -1); XCTAssertFalse(kept.subtitlePicked)
        XCTAssertNil(picks.settled(at: 140, leaving: true, source: source, audio: 2, subtitle: 3, arrived: false), "still not here when the viewer leaves")
        XCTAssertEqual(picks.settled(at: 150, source: source, audio: 2, subtitle: 3, arrived: true)?.subtitle, 3, "here after all")
    }

    func testASubtitleThatNeverArrivesLeavesTheFilmAlone() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        PlaybackController.subtitleTries = 1
        defer { PlaybackController.subtitleTries = 5 }
        let controller = await open(try app())
        defer { controller.close() }
        play(controller)
        await wait { controller.subtitleLine != nil }
        XCTAssertNotNil(controller.subtitleLine, "a short line says so")
        XCTAssertNil(controller.error)
        controller.selectSubtitle(-1)
        await wait { FilmServer.answered.contains("POST /Sessions/Playing/Progress") }
        XCTAssertEqual(FilmServer.answered, ["POST /Sessions/Playing", "POST /Sessions/Playing/Progress"], "the server still hears of the film")
        XCTAssertNil(controller.subtitleLine)
    }

    /// The connection goes partway. When pieces of a converted film can't be had the player leaves them out and says it has
    /// ended, as it does when the server's list closes early; at other times it only stops. None is the end of the film.
    func testAFilmThatStopsLoadingIsNotOver() async throws {
        for (said, lengths) in [(AVPlayerItem.didPlayToEndTimeNotification, [7_200.0, 735]), (AVPlayerItem.didPlayToEndTimeNotification, [735]),
                                (AVPlayerItem.failedToPlayToEndTimeNotification, [7_200])] {
            FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
            let controller = await open(try app(), page: 12 * Self.minute)
            let stream = try XCTUnwrap(controller.player.currentItem)
            controller.streamIs(lengths[0])
            play(controller, from: 720)
            await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
            controller.streamIs(lengths.last!)
            NotificationCenter.default.post(name: said, object: stream)
            XCTAssertTrue(controller.reconnecting, "it is asked for again")
            XCTAssertNil(controller.error)
            XCTAssertEqual(controller.duration, lengths[0], "a length that shrinks isn't believed")
            XCTAssertNil(controller.nextCountdown)
            controller.close()
            await wait { FilmServer.bodies("POST /Sessions/Playing/Stopped").contains { $0["Failed"] as? Bool != true } }
            let stop = try XCTUnwrap(FilmServer.bodies("POST /Sessions/Playing/Stopped").first { $0["Failed"] as? Bool != true })
            XCTAssertEqual((stop["PositionTicks"] as? NSNumber)?.int64Value, 12 * Self.minute, "its place is kept")
            XCTAssertTrue(FilmServer.bodies("POST /UserPlayedItems/film").isEmpty)
        }
    }

    /// PLAY-66: the server goes away while a film plays, plain or converted. It is asked for again as it was until the server is
    /// back, from where the viewer is by then, and to the server it stays one viewing that nobody finished.
    func testALostFilmComesBackByItself() async throws {
        PlaybackController.reconnectSecond = 0.01
        for plain in [true, false] {
            FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [plain ? Self.plainFile("film", rate: 3_000_000) : Self.file("film")]), version: nil)
            FilmServer.plain = plain
            let controller = await open(try app(), page: 12 * Self.minute)
            XCTAssertEqual(controller.decision?.method == .transcode, !plain)
            play(controller, from: 720)
            await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
            FilmServer.away = true
            let lost = controller.player.currentItem
            lose(controller)
            XCTAssertTrue(controller.player.currentItem === lost, "its last picture stays")
            XCTAssertEqual(controller.waitMessage, "Lost the connection. Reconnecting…")
            XCTAssertTrue(controller.isUnpaused && controller.isBuffering)
            XCTAssertEqual(controller.place, 720)
            await wait { FilmServer.bodies("GET /System/Info/Public").count > 3 }
            controller.seek(to: 900)
            XCTAssertEqual(controller.place, 900)
            XCTAssertNil(controller.error)
            XCTAssertEqual(FilmServer.bodies("POST /Items/film/PlaybackInfo").count, 1, "a server that isn't there isn't asked for a film")
            FilmServer.away = false
            await wait { controller.player.currentItem !== lost }
            XCTAssertNotNil(controller.player.currentItem); XCTAssertFalse(controller.player.currentItem === lost)
            let asked = FilmServer.bodies("POST /Items/film/PlaybackInfo")
            XCTAssertEqual((asked.last?["StartTimeTicks"] as? NSNumber)?.int64Value, 15 * Self.minute)
            XCTAssertEqual(asked.last?["EnableDirectPlay"] as? Bool, asked.first?["EnableDirectPlay"] as? Bool, "never a conversion for it")
            XCTAssertEqual(controller.decision?.method == .transcode, !plain)
            XCTAssertTrue(controller.isUnpaused)
            XCTAssertEqual(controller.waitMessage, "Lost the connection. Reconnecting…", "until its picture is back")
            play(controller, from: 900)
            XCTAssertNil(controller.waitMessage)
            controller.close()
            await wait { !FilmServer.bodies("POST /Sessions/Playing/Stopped").isEmpty }
            XCTAssertEqual(FilmServer.bodies("POST /Sessions/Playing").count, 1, "one play")
            XCTAssertEqual(FilmServer.bodies("POST /Sessions/Playing/Stopped").map { $0["Failed"] as? Bool ?? false }, [false])
            XCTAssertTrue(FilmServer.bodies("POST /UserPlayedItems/film").isEmpty)
        }
    }

    /// PLAY-66: a server that stays away is given up after thirty asks, five minutes. Then the error, its place and Try again.
    func testAServerThatStaysAwayIsGivenUp() async throws {
        PlaybackController.reconnectSecond = 0.001
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        let controller = await open(try app(), page: 12 * Self.minute)
        defer { controller.close() }
        play(controller, from: 720)
        await wait { !FilmServer.bodies("POST /Sessions/Playing").isEmpty }
        FilmServer.away = true
        lose(controller)
        controller.userPause()
        // Thirty asks take a slow machine more than one wait.
        for _ in 0..<6 where controller.error == nil { await wait { controller.error != nil } }
        XCTAssertEqual(controller.error, "Couldn't reach your server. Check your connection and try again.")
        XCTAssertEqual(FilmServer.bodies("GET /System/Info/Public").count, 30)
        XCTAssertNil(controller.waitMessage)
        XCTAssertEqual(controller.place, 720)
        await wait { !FilmServer.bodies("POST /Sessions/Playing/Stopped").isEmpty }
        // It had played, and the server keeps no place from a stop that says it failed.
        let stop = try XCTUnwrap(FilmServer.bodies("POST /Sessions/Playing/Stopped").last)
        XCTAssertNotEqual(stop["Failed"] as? Bool, true)
        XCTAssertEqual((stop["PositionTicks"] as? NSNumber)?.int64Value, 7_200_000_000)
        FilmServer.away = false
        controller.retry()
        await wait { controller.player.currentItem != nil }
        XCTAssertNil(controller.error)
        XCTAssertTrue(controller.isUnpaused, "Try again plays")
        XCTAssertEqual(controller.place, 720)
    }

    /// PLAY-66: a stream that breaks off again and again while the server answers is a file that doesn't play. A plain one is
    /// converted once, and a conversion ends in the error.
    func testAFileThatKeepsBreakingOffIsTheFilesFault() async throws {
        PlaybackController.reconnectSecond = 0.001
        for plain in [true, false] {
            FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [plain ? Self.plainFile("film", rate: 3_000_000) : Self.file("film")]), version: nil)
            FilmServer.plain = plain
            let controller = await open(try app(), page: 12 * Self.minute)
            play(controller, from: 720)
            for opened in 2...4 {
                let lost = controller.player.currentItem
                lose(controller)
                XCTAssertNil(controller.error)
                await wait { FilmServer.bodies("POST /Items/film/PlaybackInfo").count == opened && controller.player.currentItem !== lost }
                XCTAssertEqual(controller.decision?.method == .transcode, !plain)
            }
            lose(controller)
            if plain {
                await wait { controller.decision?.method == .transcode }
                XCTAssertEqual(controller.decision?.method, .transcode)
                lose(controller)
            }
            XCTAssertEqual(controller.error, "The video stopped loading. Try again, or go back.")
            controller.close()
        }
    }

    /// PLAY-02: no answer before the first picture isn't a file that can't play. It is asked for once more as it is, then that's said.
    func testAServerThatIsSlowToAnswerIsNotAskedToConvert() async throws {
        FilmServer.reset(item: Self.film(place: 12 * Self.minute, watched: "2026-01-01T00:00:00Z", files: [Self.plainFile("film", rate: 3_000_000)]), version: nil)
        FilmServer.plain = true
        let controller = await open(try app(), page: 12 * Self.minute)
        defer { controller.close() }
        let silence = NSError(domain: AVFoundationErrorDomain, code: -11800, userInfo: [NSUnderlyingErrorKey: URLError(.timedOut) as NSError])
        let first = controller.player.currentItem
        lose(controller, silence)
        XCTAssertNil(controller.error)
        await wait { controller.player.currentItem != nil && controller.player.currentItem !== first }
        XCTAssertEqual(controller.decision?.method, .directPlay)
        lose(controller, silence)
        XCTAssertEqual(controller.error, "The server hasn't sent any of this title. Try again, or go back.")
        XCTAssertEqual(FilmServer.bodies("POST /Items/film/PlaybackInfo").count, 2)
        XCTAssertEqual(controller.place, 720)
    }

    /// PLAY-26: a conversion that arrives slower than it plays is asked for again smaller. One that is well
    /// ahead isn't, however slow a single piece came.
    func testAConvertedFilmIsLoweredOnlyWhenItFallsBehind() async throws {
        // The last one stands still with twenty seconds loaded, and AVPlayer doesn't go on.
        for (ahead, waiting, lowered) in [(3_000, false, true), (30_000, false, false), (20_000, true, true)] {
            FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
            let controller = await open(try app())
            defer { controller.close() }
            play(controller)
            // 14.4 Mbps of film in every second, fetched at 5 Mbps, and a little less than plays.
            for second in 0...30 where !controller.loweringQuality {
                let film = second * 900
                controller.arrived(bytes: 200_000 + film * 1_800, estimate: 5_000_000, bufferedMs: ahead + film, positionMs: waiting ? 0 : second * 1_000, nowMs: second * 1_000, waiting: waiting)
            }
            XCTAssertEqual(controller.loweringQuality, lowered)
            await wait { FilmServer.bodies("POST /Items/film/PlaybackInfo").count == (lowered ? 2 : 1) }
            let asked = FilmServer.bodies("POST /Items/film/PlaybackInfo").compactMap { ($0["MaxStreamingBitrate"] as? NSNumber)?.intValue }
            XCTAssertEqual(asked, lowered ? [20_000_000, 4_000_000] : [20_000_000])
        }
    }

    /// A step under 4 Mbps is asked for as it is: picked in the player, set for mobile data, or lowered to by itself.
    func testStepsUnderFourAreAskedForAsTheyAre() async throws {
        UserDefaults.standard.set(2, forKey: "meteredBitrateMbps")
        defer { UserDefaults.standard.removeObject(forKey: "meteredBitrateMbps") }
        func asked() -> [Int] { FilmServer.bodies("POST /Items/film/PlaybackInfo").compactMap { ($0["MaxStreamingBitrate"] as? NSNumber)?.intValue } }
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let controller = await open(try app())
        defer { controller.close() }
        play(controller)
        controller.networkIs(.metered)
        await wait { asked().count == 2 }
        controller.setQuality(1)
        await wait { asked().count == 3 }
        XCTAssertEqual(asked(), [20_000_000, 2_000_000, 1_000_000])

        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let slow = await open(try app())
        defer { slow.close() }
        play(slow)
        for second in 0...30 where !slow.loweringQuality {
            let film = second * 900
            slow.arrived(bytes: 200_000 + film * 1_800, estimate: 2_600_000, bufferedMs: 3_000 + film, positionMs: second * 1_000, nowMs: second * 1_000)
        }
        await wait { asked().count == 2 }
        XCTAssertEqual(asked(), [20_000_000, 2_000_000])
    }

    /// PLAY-26: nine short seconds, a skip and nine more aren't a connection that is too slow; ten without a break are.
    func testASkipStartsTheMeasuringOver() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let controller = await open(try app())
        defer { controller.close() }
        play(controller)
        func look(_ second: Int) {
            let film = second * 900
            controller.arrived(bytes: 200_000 + film * 1_800, estimate: 5_000_000, bufferedMs: 3_000 + film, positionMs: second * 1_000, nowMs: second * 1_000)
        }
        for second in 0...9 { look(second) }
        controller.seek(to: 300)
        for second in 10...18 { look(second) }
        XCTAssertFalse(controller.loweringQuality)
        for second in 19...30 where !controller.loweringQuality { look(second) }
        XCTAssertTrue(controller.loweringQuality)
    }

    /// PLAY-26: on the way out of the house a film that plays as it is and fits the new limit goes on without a word; one that
    /// is too heavy, and any conversion, is asked for again under it.
    func testAnotherNetworkLeavesAFilmThatFitsAlone() async throws {
        for (plain, rate, asks) in [(true, 3_900_000, 1), (true, 8_000_000, 2), (false, 3_000_000, 2)] {
            FilmServer.reset(item: Self.film(place: 0, watched: "", files: [plain ? Self.plainFile("film", rate: 3_000_000) : Self.file("film")]), version: nil)
            FilmServer.plain = plain; FilmServer.rate = rate
            let controller = await open(try app())
            defer { controller.close() }
            play(controller)
            controller.networkIs(.metered)
            controller.networkIs(.metered)
            await wait { FilmServer.bodies("POST /Items/film/PlaybackInfo").count >= 2 }
            let asked = FilmServer.bodies("POST /Items/film/PlaybackInfo")
            XCTAssertEqual(asked.count, asks, "plain=\(plain) \(rate)")
            if asks == 2 { XCTAssertEqual((asked.last?["MaxStreamingBitrate"] as? NSNumber)?.intValue, 4_000_000) }
        }
    }

    /// The account keeps how a library is sorted. Another device's order is used, one made while something else is being saved
    /// isn't lost, and what this version doesn't know about the library stays.
    func testAnAccountKeepsHowALibraryIsSorted() async throws {
        FilmServer.reset(item: Self.film(place: 0, watched: "", files: [Self.file("film")]), version: nil)
        let kept = #"{"libraries":{"films":{"sortBy":"DateCreated","descending":true,"size":"Large"},"shows":{"sortBy":"CommunityRating"}},"later":1}"#
        FilmServer.settings = String(decoding: try JSONSerialization.data(withJSONObject: ["Id": "x", "CustomPrefs": ["pictureshow.home.v1": kept, "other": "y"]]), as: UTF8.self)
        let app = try app()
        let library = MediaItem(id: "films", name: "Films", type: "CollectionFolder")
        let model = LibraryGridModel(library: library)
        await model.reset(app: app)
        XCTAssertEqual(model.query.sort, .dateAdded); XCTAssertTrue(model.query.descending)
        XCTAssertTrue(FilmServer.bodies("POST /DisplayPreferences/usersettings").isEmpty, "opening a library changes nothing")

        async let other: Void = app.setSeparateNextUp(true)
        await wait { app.homeLayoutSaving }
        model.query.sort = .runtime
        await model.reset(app: app)
        await other
        await wait { !app.homeLayoutSaving && app.homeLayoutPending.isEmpty }
        let document = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(FilmServer.settings.utf8)) as? [String: Any])
        let custom = try XCTUnwrap(document["CustomPrefs"] as? [String: String])
        let layout = try XCTUnwrap(try JSONSerialization.jsonObject(with: Data(try XCTUnwrap(custom["pictureshow.home.v1"]).utf8)) as? [String: Any])
        let libraries = try XCTUnwrap(layout["libraries"] as? [String: [String: Any]])
        XCTAssertEqual(libraries["films"]?["sortBy"] as? String, "Runtime"); XCTAssertEqual(libraries["films"]?["size"] as? String, "Large")
        XCTAssertEqual(libraries["shows"]?["sortBy"] as? String, "CommunityRating")
        XCTAssertEqual(layout["mergeWatching"] as? Bool, false); XCTAssertEqual(layout["later"] as? Int, 1); XCTAssertEqual(custom["other"], "y")
        XCTAssertEqual(LibraryGridModel.saved(library, in: app.homeLayout).sort, .runtime)
    }

    /// One that really reaches its end is over.
    func testAFilmThatReachesItsEndIsOver() async throws {
        let place: Int64 = 71_800_000_000
        FilmServer.reset(item: Self.film(place: place, watched: "2026-01-01T00:00:00Z", files: [Self.file("film")]), version: nil)
        let controller = await open(try app(), page: place)
        controller.streamIs(7_190)
        play(controller, from: 7_180)
        controller.reachedEnd(current: true)
        XCTAssertNil(controller.error)
        XCTAssertTrue(controller.finished)
    }
}
