// SPDX-License-Identifier: MPL-2.0
import XCTest
@testable import PictureshowCore

private final class StubProtocol: URLProtocol {
    static var handler: ((URLRequest) throws -> (Int, Data))?
    static var responseURL: URL?
    static var location: String?
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        do {
            let (status, data) = try Self.handler!(request)
            client?.urlProtocol(self, didReceive: HTTPURLResponse(url: Self.responseURL ?? request.url!, statusCode: status, httpVersion: "HTTP/1.1", headerFields: ["Content-Type":"application/json"].merging(status == 301 ? Self.location.map { ["Location": $0] } ?? [:] : [:]) { a, _ in a })!, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data); client?.urlProtocolDidFinishLoading(self)
        } catch { client?.urlProtocol(self, didFailWithError: error) }
    }
    override func stopLoading() {}
}

final class ClientTests: XCTestCase {
    var client: JellyfinClient!
    let server = Server(url: URL(string: "https://example.test/base")!)
    var account: Account { Account(server: server, userId: "user", username: "Viewer", accessToken: "private", deviceID: "account-device") }
    override func setUp() {
        let c = URLSessionConfiguration.ephemeral; c.protocolClasses = [StubProtocol.self]
        client = JellyfinClient(deviceID: "install-device", session: URLSession(configuration: c))
    }
    override func tearDown() { StubProtocol.handler = nil; StubProtocol.responseURL = nil; StubProtocol.location = nil }
    func json(_ text: String) -> Data { Data(text.utf8) }
    func body(_ request: URLRequest) throws -> [String:Any] {
        var data = request.httpBody ?? Data()
        if let stream = request.httpBodyStream {
            stream.open(); defer { stream.close() }
            var b = [UInt8](repeating: 0, count: 4096)
            while stream.hasBytesAvailable { let n = stream.read(&b, maxLength: b.count); if n <= 0 { break }; data.append(b, count: n) }
        }
        return try JSONSerialization.jsonObject(with: data) as! [String:Any]
    }
    /// AUTH-30: a wrong current password is said as such, a viewer stays signed in, and the picture goes out as text with its type.
    func testOwnPasswordAndPicture() async throws {
        var sent: [String: Any] = [:]
        StubProtocol.handler = { request in sent = try self.body(request); return (403, Data()) }
        do { try await client.changePassword(account, current: "wrong", new: "next"); XCTFail("a wrong password passed") }
        catch { XCTAssertEqual(error as? PasswordProblem, .wrong) }
        XCTAssertEqual(sent as? [String: String], ["CurrentPw": "wrong", "NewPw": "next"])

        var type: String?, text = Data()
        StubProtocol.handler = { request in
            type = request.value(forHTTPHeaderField: "Content-Type")
            if let stream = request.httpBodyStream {
                stream.open(); defer { stream.close() }
                var bytes = [UInt8](repeating: 0, count: 64)
                while stream.hasBytesAvailable { let n = stream.read(&bytes, maxLength: 64); if n <= 0 { break }; text.append(bytes, count: n) }
            }
            return (204, Data())
        }
        try await client.setPicture(account, jpeg: Data([0xFF, 0xD8, 0xFF]))
        XCTAssertEqual(type, "image/jpeg")
        XCTAssertEqual(text, Data("/9j/".utf8))
    }

    /// AUTH-29: away from home an address without encryption is asked about, not used; a server that sends on to its own https
    /// is used there, and no other way round.
    func testWithoutEncryptionTheViewerIsAskedFirst() async throws {
        let info = json(#"{"ProductName":"Jellyfin Server","Version":"10.11.0","Id":"one","ServerName":"Films"}"#)
        StubProtocol.handler = { request in
            guard request.url?.scheme == "http" else { throw URLError(.cannotConnectToHost) }
            return (200, info)
        }
        do { _ = try await client.discover(address: "films.example.test"); XCTFail("used without a question") }
        catch { XCTAssertEqual(error as? ClientError, .unencrypted(URL(string: "http://films.example.test")!)) }
        let agreed = try await client.discover(address: "http://films.example.test"), home = try await client.discover(address: "films.lan")
        XCTAssertEqual(agreed.url.absoluteString, "http://films.example.test")
        XCTAssertEqual(home.url.absoluteString, "http://films.lan")

        StubProtocol.location = "https://films.example.test:8443/System/Info/Public"
        StubProtocol.handler = { $0.url?.scheme == "http" ? (301, Data()) : $0.url?.port == 8443 ? (200, info) : (502, Data()) }
        let moved = try await client.discover(address: "http://films.example.test")
        XCTAssertEqual(moved.url.absoluteString, "https://films.example.test:8443")
        StubProtocol.location = "http://films.example.test/System/Info/Public"
        StubProtocol.handler = { $0.url?.scheme == "https" ? (301, Data()) : (200, info) }
        do { _ = try await client.discover(address: "films.example.test"); XCTFail("went on without encryption") }
        catch { XCTAssertEqual(error as? ClientError, .unencrypted(URL(string: "http://films.example.test")!)) }
    }
    /// BROWSE-06: a long show in a collection plays past its first 200 episodes, without its specials, and one that can't be
    /// read stops the start: the title after it would play as if the show weren't there.
    func testACollectionPlaysAWholeShowOrSaysWhy() async throws {
        var asked: [String] = []
        StubProtocol.handler = { request in
            let start = Int(URLComponents(url: request.url!, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "startIndex" }?.value ?? "") ?? 0
            asked.append(String(start))
            let page = (start..<min(start + 200, 250)).map { #"{"Id":"e\#($0)","Name":"E","Type":"Episode","ParentIndexNumber":\#($0 < 10 ? 0 : 1)}"# }
            return (200, self.json(#"{"Items":[\#(page.joined(separator: ","))],"TotalRecordCount":250}"#))
        }
        let show = MediaItem(id: "show", name: "Show", type: "Series"), film = MediaItem(id: "film", name: "Film", type: "Movie")
        let read = try await client.read(ListReader([show, film]), account: account, upTo: 300), all = read.out
        XCTAssertTrue(read.finished)
        XCTAssertEqual(asked, ["0", "200"])
        XCTAssertEqual(all.count, 241)
        XCTAssertEqual(all.first?.id, "e10"); XCTAssertEqual(all.last?.id, "film")
        StubProtocol.handler = { _ in (500, Data()) }
        let failed = try await client.read(ListReader([show, film]), account: account, upTo: 300)
        XCTAssertTrue(failed.failed, "A show that can't be read isn't passed over"); XCTAssertTrue(failed.out.isEmpty)
    }
    /// BROWSE-08: a viewer who has only started a film still gets Continue watching and rows that start from it. The Apple
    /// page once asked for neither, and nothing on it said a row was missing.
    func testAFilmLibraryRecommendsFromAStartedFilm() async throws {
        StubProtocol.handler = { request in
            let parts = URLComponents(url: request.url!, resolvingAgainstBaseURL: false)!
            func value(_ key: String) -> String? { parts.queryItems?.first { $0.name == key }?.value }
            if parts.path.hasSuffix("/Similar") {
                XCTAssertTrue(parts.path.hasSuffix("Items/started/Similar"), parts.path)
                return (200, self.json(#"{"Items":[{"Id":"close","Name":"Close","Type":"Movie"},{"Id":"show","Name":"A show","Type":"Series"}]}"#))
            }
            XCTAssertEqual(value("parentId"), "films", parts.path)
            if parts.path.hasSuffix("Movies/Recommendations") { return (200, self.json("[]")) }
            if parts.path.hasSuffix("UserItems/Resume") {
                return (200, self.json(#"{"Items":[{"Id":"started","Name":"Started","Type":"Movie","Genres":["Drama"]}]}"#))
            }
            switch (value("filters"), value("sortBy")) {
            case ("IsPlayed", _), ("IsFavorite", _): return (200, self.json(#"{"Items":[]}"#))
            case ("IsUnplayed", _): return (200, self.json(#"{"Items":[{"Id":"started","Name":"Started","Type":"Movie"},{"Id":"drama","Name":"Drama","Type":"Movie"}]}"#))
            case (_, "DateCreated"): return (200, self.json(#"{"Items":[{"Id":"new","Name":"New","Type":"Movie"}]}"#))
            case (_, "PremiereDate"): return (503, Data())
            default: return (200, self.json(#"{"Items":[{"Id":"best","Name":"Best","Type":"Movie"}]}"#))
            }
        }
        var films = MediaItem(id: "films", name: "Films", type: "CollectionFolder"), last: [HomeRow] = []
        films.collectionType = "movies"
        for await rows in client.libraryRows(account: account, library: films) {
            XCTAssertEqual(rows.prefix(last.count).map(\.id), last.map(\.id), "a row never pushes down one already shown")
            last = rows
        }
        XCTAssertEqual(last.map(\.title), ["Continue watching", "Because you watched Started", "Recently added", "Unwatched in Drama", "Top rated"])
        XCTAssertEqual(last.map { $0.items.map(\.id) }, [["started"], ["close"], ["new"], ["drama"], ["best"]])
    }
    func testEmptySearchRetriesWithTheLibraryTitleAndRemembersItsWords() async throws {
        var titleReads = 0
        var correctedRequests = 0
        let lock = NSLock()
        StubProtocol.handler = { request in
            lock.lock()
            defer { lock.unlock() }
            let items = URLComponents(url: request.url!, resolvingAgainstBaseURL: false)!.queryItems!
            func value(_ key: String) -> String? { items.first { $0.name == key }?.value }
            guard let term = value("searchTerm") else {
                XCTAssertEqual(value("includeItemTypes"), "Movie,Series,BoxSet")
                XCTAssertEqual(value("recursive"), "true")
                titleReads += 1
                if value("userId") == "other" { return (503, Data()) }
                return (200, self.json(#"{"Items":[{"Name":"Adventure Time"}]}"#))
            }
            if term == "Adventure Time" {
                correctedRequests += 1
                if value("includeItemTypes") == "Series" {
                    return (200, self.json(#"{"Items":[{"Id":"series","Name":"Adventure Time","Type":"Series"}]}"#))
                }
            }
            if term == "failed", value("includeItemTypes") == "Movie" { return (503, Data()) }
            return (200, self.json(#"{"Items":[]}"#))
        }
        let failed = try await client.catalogSearch(account: account, query: "failed")
        XCTAssertNil(failed.showingFor)
        XCTAssertEqual(titleReads, 0)
        for query in ["advnture time", "adventrue tiem"] {
            let result = try await client.catalogSearch(account: account, query: query)
            XCTAssertEqual(result.query, query)
            XCTAssertEqual(result.showingFor, "Adventure Time")
            XCTAssertEqual(result.rows[.shows]?.map(\.id), ["series"])
            XCTAssertEqual(result.recentQuery, "Adventure Time")
        }
        XCTAssertEqual(titleReads, 1)
        XCTAssertEqual(correctedRequests, 2 * SearchKind.allCases.count)

        var other = account
        other.userId = "other"
        let empty = try await client.catalogSearch(account: other, query: "advnture time")
        XCTAssertTrue(empty.isEmpty)
        XCTAssertNil(empty.showingFor)
        XCTAssertNil(empty.failed)
        XCTAssertEqual(titleReads, 2)
        XCTAssertEqual(correctedRequests, 2 * SearchKind.allCases.count)
    }

    func testReportAttemptRecordsActualStatusAndFixedFailureCategories() async throws {
        let body: [String:Any] = ["ItemId":"item", "PositionTicks": 123_450_000]
        for code in [204, 503, 401] {
            StubProtocol.handler = { request in
                XCTAssertEqual(request.url?.path, "/base/Sessions/Playing/Progress")
                XCTAssertEqual(try self.body(request)["PositionTicks"] as? Int, 123_450_000)
                return (code, Data())
            }
            let result = await client.sendReportAttempt(account: account, kind: "progress", body: body)
            XCTAssertEqual(result.status, code)
            XCTAssertEqual(result.failure, code == 204 ? "none" : "http")
            XCTAssertEqual(result.succeeded, code == 204)
            XCTAssertGreaterThanOrEqual(result.elapsedMs, 0)
        }
        for (code, category) in [(URLError.timedOut,"timeout"), (.cancelled,"cancelled"), (.notConnectedToInternet,"network")] {
            StubProtocol.handler = { _ in throw URLError(code) }
            let result = await client.sendReportAttempt(account: account, kind: "stop", body: body)
            XCTAssertNil(result.status); XCTAssertEqual(result.failure, category)
        }
        StubProtocol.responseURL = URL(string: "https://foreign.example.test/response")!
        StubProtocol.handler = { _ in (204, Data()) }
        let unsafe = await client.sendReportAttempt(account: account, kind: "start", body: body)
        XCTAssertEqual(unsafe.status, 204); XCTAssertEqual(unsafe.failure, "invalidresponse")
    }

    func testArtworkAuthenticatesOnlySameOriginAndRejectsForeignResponses() async throws {
        var calls = 0
        let bytes = Data([0xFF, 0xD8, 0xFF, 0xD9])
        StubProtocol.handler = { request in
            calls += 1
            XCTAssertEqual(request.url?.host, "example.test")
            XCTAssertFalse(request.url!.absoluteString.contains("legacy-token"))
            let authorization = request.value(forHTTPHeaderField: "Authorization")!
            XCTAssertTrue(authorization.contains("account-device"))
            XCTAssertFalse(authorization.contains("install-device"))
            return (200, bytes)
        }
        do {
            _ = try await client.imageData(account: account, url: URL(string: "https://foreign.test/image.jpg")!)
            XCTFail("External image URL must fail before any authenticated request")
        } catch { XCTAssertEqual(error as? ClientError, .unsafeStreamURL) }
        XCTAssertEqual(calls, 0)
        let image = URL(string: "https://example.test/base/Items/i/Images/Primary?ApiKey=legacy-token&tag=one")!
        let result = try await client.imageData(account: account, url: image)
        XCTAssertEqual(result, bytes)
        XCTAssertEqual(calls, 1)
        // Production OriginRedirects rejects a foreign redirect before following it. This injected
        // session additionally verifies the final-response defense, independent of that delegate.
        StubProtocol.responseURL = URL(string: "https://foreign.test/image.jpg")!
        do {
            _ = try await client.imageData(account: account, url: image)
            XCTFail("A foreign final response must not be accepted")
        } catch { XCTAssertEqual(error as? ClientError, .unsafeStreamURL) }
        XCTAssertEqual(calls, 2)
    }
    /// The server is still writing a size it was asked for the first time: what comes meanwhile isn't kept, and asked for again.
    func testAPictureThatIsStillBeingWrittenIsAskedForAgain() async throws {
        let whole = Data([0xff, 0xd8, 0xff, 0xe0] + [UInt8](repeating: 7, count: 400) + [0xff, 0xd9]), url = URL(string: "https://example.test/base/Items/i/Images/Primary")!
        for early in [Data(), whole.prefix(200), whole.prefix(200) + Data(count: whole.count - 200)] {
            var calls = 0
            StubProtocol.handler = { _ in calls += 1; return (200, calls == 1 ? early : whole) }
            let got = try await client.imageData(account: account, url: url)
            XCTAssertEqual(got, whole); XCTAssertEqual(calls, 2)
        }
        StubProtocol.handler = { _ in (200, Data()) }
        do { _ = try await client.imageData(account: account, url: url); XCTFail("Nothing is no picture") } catch { XCTAssertEqual(error as? ClientError, .invalidResponse) }
    }
    // Ports AccountDeviceRequestsTest / DetailResumeHttpTest: account identity and list UserData survive process recreation.
    func testDetailUsesListUserDataAndAccountBoundIdentity() async throws {
        var paths: [String] = []
        StubProtocol.handler = { request in
            paths.append(request.url!.path)
            XCTAssertTrue(request.value(forHTTPHeaderField: "Authorization")!.contains("account-device"))
            XCTAssertFalse(request.value(forHTTPHeaderField: "Authorization")!.contains("install-device"))
            if request.url!.path.hasSuffix("/Items/i") { return (200, self.json(#"{"Id":"i","Name":"Movie","Type":"Movie","Overview":"Keep detail","UserData":{"PlaybackPositionTicks":0}}"#)) }
            XCTAssertEqual(URLComponents(url: request.url!, resolvingAgainstBaseURL: false)!.queryItems!.first(where: { $0.name == "ids" })!.value, "i")
            return (200, self.json(#"{"Items":[{"Id":"i","UserData":{"PlaybackPositionTicks":700000000}}]}"#))
        }
        let item = try await client.item(account: account, id: "i")
        XCTAssertEqual(item.userData.playbackPositionTicks, 700_000_000)
        XCTAssertEqual(item.overview, "Keep detail"); XCTAssertEqual(paths, ["/base/Items/i", "/base/Items"])
    }
    // Ports PlaybackClientTest: actual POST wire JSON negotiates a truthful Apple profile and selected tracks.
    func testPlaybackNegotiatesHLSAndReportsResumeWithAccountIdentity() async throws {
        var reports: [String:[String:Any]] = [:]
        StubProtocol.handler = { request in
            XCTAssertTrue(request.value(forHTTPHeaderField: "Authorization")!.contains("account-device"))
            let body = try self.body(request)
            if request.url!.path.hasSuffix("PlaybackInfo") {
                XCTAssertEqual(body["StartTimeTicks"] as? Int, 300_000_000)
                XCTAssertEqual(body["AudioStreamIndex"] as? Int, 2); XCTAssertEqual(body["SubtitleStreamIndex"] as? Int, 3)
                XCTAssertEqual(body["EnableDirectPlay"] as? Bool, false); XCTAssertEqual(body["EnableDirectStream"] as? Bool, false)
                let profile = body["DeviceProfile"] as! [String:Any]
                let direct = profile["DirectPlayProfiles"] as! [[String:Any]]
                XCTAssertEqual(direct[0]["VideoCodec"] as? String, "h264")
                XCTAssertFalse((direct[0]["Container"] as? String ?? "").contains("mkv"))
                let hls = profile["TranscodingProfiles"] as! [[String:Any]]
                XCTAssertEqual(hls[0]["Protocol"] as? String, "hls")
                return (200, self.json(#"{"PlaySessionId":"play-session","MediaSources":[{"Id":"src","TranscodingUrl":"/videos/i/master.m3u8?StartTimeTicks=300000000&ApiKey=private"}]}"#))
            }
            reports[request.url!.path] = body
            return (204, Data())
        }
        let decision = try await client.prepare(account: account, itemID: "i", startTicks: 300_000_000, audioIndex: 2, subtitleIndex: 3)
        try await client.reportStart(account: account, decision: decision, positionTicks: decision.startTicks)
        try await client.reportProgress(account: account, decision: decision, positionTicks: decision.serverPositionTicks(playerSeconds: 42), paused: true)
        try await client.reportStopped(account: account, decision: decision, positionTicks: decision.serverPositionTicks(playerSeconds: 43))
        XCTAssertEqual(reports["/base/Sessions/Playing/Progress"]?["PositionTicks"] as? Int, 420_000_000)
        XCTAssertEqual(reports["/base/Sessions/Playing/Progress"]?["IsPaused"] as? Bool, true)
        XCTAssertEqual(reports["/base/Sessions/Playing/Stopped"]?["PlaySessionId"] as? String, "play-session")
        XCTAssertEqual(reports["/base/Sessions/Playing/Stopped"]?["PositionTicks"] as? Int, 430_000_000)
    }
    /// Every step reaches the server as itself, in the request and in the profile. One that isn't known would ask for 200 Mbps.
    func testEveryQualityStepIsAskedForAsItself() async throws {
        for step in PlaybackQuality.rates {
            StubProtocol.handler = { request in
                let body = try self.body(request)
                XCTAssertEqual(body["MaxStreamingBitrate"] as? Int, step * 1_000_000)
                XCTAssertEqual((body["DeviceProfile"] as? [String: Any])?["MaxStreamingBitrate"] as? Int, step * 1_000_000)
                return (200, self.json(#"{"MediaSources":[{"Id":"source","TranscodingUrl":"/Videos/movie/master.m3u8?VideoCodec=h264"}],"PlaySessionId":"s"}"#))
            }
            _ = try await client.prepare(account: account, itemID: "movie", mediaSourceID: "source", preferences: PlaybackPreferences(bitrateMbps: step))
        }
        XCTAssertEqual(PlaybackQuality.rates.suffix(3), [3, 2, 1])
    }
    func testAudioTrackHLSKeepsVideoCopyAndAppliesUserBitrate() async throws {
        StubProtocol.handler = { request in
            let body = try self.body(request)
            XCTAssertEqual(body["EnableDirectPlay"] as? Bool, false)
            XCTAssertEqual(body["AllowVideoStreamCopy"] as? Bool, true, "Audio changes must not universally force video encode")
            XCTAssertEqual(body["AllowAudioStreamCopy"] as? Bool, true)
            XCTAssertEqual(body["MaxStreamingBitrate"] as? Int, 4_000_000)
            XCTAssertEqual((body["DeviceProfile"] as? [String:Any])?["MaxStreamingBitrate"] as? Int, 4_000_000)
            XCTAssertEqual(body["MediaSourceId"] as? String, "source")
            return (200, self.json(#"{"MediaSources":[{"Id":"source","TranscodingUrl":"/Videos/movie/master.m3u8?VideoCodec=copy&AudioCodec=aac"}],"PlaySessionId":"bound"}"#))
        }
        let decision = try await client.prepare(account: account, itemID: "movie", audioIndex: 2, subtitleIndex: -1, mediaSourceID: "source", preferences: PlaybackPreferences(bitrateMbps: 4), forceHLS: true)
        XCTAssertEqual(decision.method, .transcode)
        XCTAssertEqual(decision.playSessionId, "bound")
        XCTAssertTrue(decision.url.absoluteString.contains("VideoCodec=copy"))
    }
    func testFailedResumeShelfDoesNotHideLibrariesNextUpOrLatest() async throws {
        StubProtocol.handler = { request in
            switch request.url!.lastPathComponent {
            case self.account.userId: return (200, self.json(#"{"Configuration":{}}"#))
            case "UserViews": return (200, self.json(#"{"Items":[{"Id":"library","Name":"Movies","CollectionType":"movies"}]}"#))
            case "Resume": return (503, Data())
            case "NextUp": return (200, self.json(#"{"Items":[{"Id":"episode","Name":"Episode"}]}"#))
            case "Items": return (200, self.json(#"{"Items":[{"Id":"movie","Name":"Movie"}]}"#))
            default: XCTFail("Unexpected endpoint"); return (500, Data())
            }
        }
        let content = try await client.homeContent(account: account)
        XCTAssertEqual(content.rows.map(\.id), ["nextup", "latest:library", "libraries"])
        XCTAssertEqual(content.warnings.count, 1); XCTAssertTrue(content.warnings[0].hasPrefix("Continue watching:"))
    }
    func testResumeReadStartsWhileSavedShelfOrderIsStillLoading() async throws {
        let began = expectation(description: "Resume request sent")
        StubProtocol.handler = { request in
            switch request.url?.lastPathComponent {
            case "Resume":
                began.fulfill()
                return (200, self.json(#"{"Items":[{"Id":"movie","Name":"Movie"}]}"#))
            case self.account.userId: return (200, self.json(#"{"Configuration":{}}"#))
            default: return (200, self.json(#"{"Items":[]}"#))
            }
        }
        let content = try await client.homeContent(account: account, loadPreferences: {
            await self.fulfillment(of: [began], timeout: 5)
            return HomePreferences(mergeWatching: false)
        })
        XCTAssertEqual(content.rows.map(\.id), ["resume"])
    }

    @MainActor
    func testFirstWatchingRowSharesShowDateUntilCatalogChangesOrViewerRefreshes() async throws {
        let recent = "2026-12-10T12:00:00Z", older = "2026-12-01T12:00:00Z"
        var reads: [String] = []
        var serverDate = recent
        var episodeIDs = ["next", "copy"]
        StubProtocol.handler = { request in
            switch request.url!.lastPathComponent {
            case "Resume":
                return (200, self.json(#"{"Items":[{"Id":"film","Type":"Movie","UserData":{"PlaybackPositionTicks":10,"LastPlayedDate":"2026-12-05T12:00:00Z"}}]}"#))
            case "NextUp":
                let episodes = episodeIDs.map { ["Id": $0, "Type": "Episode", "SeriesId": "show"] }
                return (200, try JSONSerialization.data(withJSONObject: ["Items": episodes]))
            case "Items":
                let query = URLComponents(url: request.url!, resolvingAgainstBaseURL: false)!.queryItems!
                let fields = Dictionary(uniqueKeysWithValues: query.map { ($0.name, $0.value!) })
                let viewer = try XCTUnwrap(fields["userId"])
                XCTAssertEqual(fields, ["parentId": "show", "recursive": "true", "includeItemTypes": "Episode",
                                        "sortBy": "DatePlayed", "sortOrder": "Descending", "limit": "1",
                                        "userId": viewer, "enableUserData": "true", "fields": "",
                                        "enableImages": "false", "enableTotalRecordCount": "false"])
                XCTAssertEqual(request.timeoutInterval, 1.2, accuracy: 0.001)
                reads.append(viewer)
                let date = viewer == self.account.userId ? serverDate : older
                return (200, self.json(#"{"Items":[{"Id":"played","UserData":{"LastPlayedDate":"\#(date)"}}]}"#))
            case "UserViews": return (200, self.json(#"{"Items":[]}"#))
            default: return (200, self.json(#"{"Configuration":{}}"#))
            }
        }
        func load(_ viewer: Account, revision: Int = 0, refresh: Bool = false, expectedDate: String) async throws {
            let next = try XCTUnwrap(episodeIDs.first)
            let expected = expectedDate == recent ? [next, "film"] : ["film", next]
            var first: [String]?
            var content = try await client.homeContent(account: viewer, catalogRevision: revision, refresh: refresh, progress: { snapshot in
                let watching = snapshot.visibleRows(preferences: .init()).first { $0.id == "watching" }
                if first == nil { first = watching?.items.map(\.id) }
            })
            for id in episodeIDs { XCTAssertEqual(content.evidence.showWatched[id], expectedDate) }
            XCTAssertEqual(first, expected)
            XCTAssertEqual(content.visibleRows(preferences: .init()).first?.items.map(\.id), expected)
            content.evidence = try await client.watchingEvidence(rows: content.rows, account: viewer, showWatched: content.evidence.showWatched)
            XCTAssertEqual(content.visibleRows(preferences: .init()).first?.items.map(\.id), expected)
        }
        try await load(account, expectedDate: recent)
        serverDate = older
        try await load(account, expectedDate: recent) // Returning to Home reuses the cached date.
        episodeIDs.insert("new-copy", at: 0)
        try await load(account, expectedDate: recent)
        XCTAssertEqual(reads, [account.userId])
        var other = account
        other.userId = "other"
        try await load(other, expectedDate: older)
        XCTAssertEqual(reads, [account.userId, other.userId])

        try await load(account, revision: 1, expectedDate: older)
        XCTAssertEqual(reads, [account.userId, other.userId, account.userId])
        serverDate = recent
        try await load(account, revision: 1, refresh: true, expectedDate: recent)
        try await load(account, revision: 1, expectedDate: recent)
        XCTAssertEqual(reads, [account.userId, other.userId, account.userId, account.userId])

        episodeIDs = ["following", "following-copy"]
        serverDate = older
        try await load(account, revision: 1, expectedDate: older)
        XCTAssertEqual(reads, [account.userId, other.userId, account.userId, account.userId, account.userId])
    }

    func testEveryHomeRowRefusedDoesNotBecomeEmptyHome() async throws {
        StubProtocol.handler = { _ in (403, Data()) }
        do { _ = try await client.homeContent(account: account); XCTFail("A refusal must reach Home") }
        catch { XCTAssertEqual(error as? ClientError, .server(403)) }
    }

    func testStopEncodingOnlyTouchesThisAccountsDeviceAndPlaySession() async throws {
        let decision = try PlayDecisions.decide(account: account, itemID: "i", response: PlaybackInfo(mediaSources: [MediaSource(transcodingUrl: "/videos/i/master.m3u8")], playSessionId: "ours"))
        var called = false
        StubProtocol.handler = { request in
            called = true
            XCTAssertEqual(request.httpMethod, "DELETE"); XCTAssertEqual(request.url!.path, "/base/Videos/ActiveEncodings")
            let query = URLComponents(url: request.url!, resolvingAgainstBaseURL: false)!.queryItems!
            XCTAssertEqual(query.first(where: { $0.name == "deviceId" })?.value, "account-device")
            XCTAssertEqual(query.first(where: { $0.name == "playSessionId" })?.value, "ours")
            XCTAssertTrue(request.value(forHTTPHeaderField: "Authorization")!.contains("account-device"))
            return (204, Data())
        }
        try await client.stopEncoding(account: account, decision: decision)
        XCTAssertTrue(called)
    }
    // Replays the observed Jellyfin 12 negotiation rule: unbound PlaybackInfo uses the
    // default external subrip track despite SubtitleStreamIndex=-1. Binding MediaSourceId
    // makes Off and explicit tracks authoritative. Removing the binding returns HLS and fails.
    func testExplicitSubtitleChoiceBindsMediaSourceBeforeNegotiation() async throws {
        var sourceBindings: [String?] = []
        StubProtocol.handler = { request in
            let body = try self.body(request)
            let binding = body["MediaSourceId"] as? String
            sourceBindings.append(binding)
            let selected = binding == "mp4-timed-text" ? (body["SubtitleStreamIndex"] as? Int ?? 0) : 0
            let direct = selected == -1 && (body["EnableDirectPlay"] as? Bool == true)
            if (body["SubtitleStreamIndex"] as? Int ?? -1) >= 0 {
                XCTAssertEqual(body["EnableDirectPlay"] as? Bool, false)
                XCTAssertEqual(body["AlwaysBurnInSubtitleWhenTranscoding"] as? Bool, true)
            }
            var source: [String:Any] = ["Id":"mp4-timed-text", "Container":"mov", "SupportsDirectPlay":direct,
                "DefaultSubtitleStreamIndex":selected,
                "MediaStreams":[["Type":"Subtitle", "Index":0, "Codec":"subrip", "IsExternal":true], ["Type":"Subtitle", "Index":1, "Codec":"mov_text"], ["Type":"Video", "Index":2, "Codec":"h264"], ["Type":"Audio", "Index":3, "Codec":"aac"]]]
            if !direct { source["TranscodingUrl"] = "/videos/film/master.m3u8?VideoCodec=h264&SubtitleStreamIndex=\(selected)&SubtitleMethod=Encode&TranscodeReasons=SubtitleCodecNotSupported" }
            return (200, try JSONSerialization.data(withJSONObject: ["MediaSources":[source], "PlaySessionId":"timed-text-session"]))
        }
        let off = try await client.prepare(account: account, itemID: "film", subtitleIndex: -1)
        XCTAssertEqual(off.method, .directPlay)
        XCTAssertEqual(off.url.path, "/base/Videos/film/stream")
        XCTAssertEqual(off.subtitleIndex, -1)
        let selected = try await client.prepare(account: account, itemID: "film", subtitleIndex: 1)
        XCTAssertEqual(selected.method, .transcode)
        XCTAssertEqual(selected.subtitleIndex, 1)
        XCTAssertEqual(selected.source.defaultSubtitleStreamIndex, 1)
        XCTAssertEqual(sourceBindings, [nil, "mp4-timed-text", nil, "mp4-timed-text"])
    }
    func testExpiredSessionIsAnErrorRatherThanEmptyHome() async throws {
        StubProtocol.handler = { _ in (401, Data()) }
        do { _ = try await client.home(account: account); XCTFail("Expected expired credentials") }
        catch { XCTAssertEqual(error as? ClientError, .invalidCredentials) }
    }
    func testSameViewerDeviceRenewalApprovesCodeWithOldAccountIdentity() async throws {
        StubProtocol.handler = { request in
            XCTAssertEqual(request.httpMethod, "POST")
            XCTAssertEqual(request.url?.path, "/base/QuickConnect/Authorize")
            XCTAssertEqual(URLComponents(url: request.url!, resolvingAgainstBaseURL: false)?.queryItems, [URLQueryItem(name: "code", value: "123456")])
            XCTAssertTrue(request.value(forHTTPHeaderField: "Authorization")!.contains("account-device"))
            return (200, self.json("true"))
        }
        try await client.authorizeQuickConnect(account: account, code: "123456")
    }
    /// AUTH-17: a 403 at sign-in names viewing hours and a turned-off account; a wrong password stays a 401.
    func testSignInForbiddenIsAnAccessRefusalNotAWrongPassword() async throws {
        StubProtocol.handler = { _ in (403, Data("Error processing request.".utf8)) }
        do { _ = try await client.signIn(server: server, username: "Viewer", password: "password"); XCTFail("signed in") }
        catch { XCTAssertEqual(error as? ClientError, .accessRefusedAtSignIn); XCTAssertTrue(error.localizedDescription.contains("viewing hours")) }
        StubProtocol.handler = { _ in (401, Data()) }
        do { _ = try await client.signIn(server: server, username: "Viewer", password: "wrong"); XCTFail("signed in") }
        catch { XCTAssertEqual(error as? ClientError, .invalidCredentials) }
        XCTAssertEqual(ClientError.server(403).errorDescription, ClientError.accessRefusal(signIn: false))
    }

    func testPasswordAndQuickConnectUseStableInstallIdentityAndNeverURLCredentials() async throws {
        var calls: [String] = []
        StubProtocol.handler = { request in
            calls.append(request.url!.path)
            XCTAssertTrue(request.value(forHTTPHeaderField: "Authorization")!.contains("install-device"))
            XCTAssertFalse(request.url!.absoluteString.contains("password"))
            if request.url!.path.hasSuffix("AuthenticateByName") {
                let b = try self.body(request); XCTAssertEqual(b["Pw"] as? String, "password")
            }
            if request.url!.path.hasSuffix("Enabled") { return (200, self.json("true")) }
            if request.url!.lastPathComponent == "Initiate" || request.url!.lastPathComponent == "Connect" { return (200, self.json(#"{"Code":"123456","Secret":"ephemeral","Authenticated":true}"#)) }
            if request.url!.path.hasSuffix("AuthenticateWithQuickConnect") { XCTAssertEqual(try self.body(request)["Secret"] as? String, "ephemeral") }
            return (200, self.json(#"{"User":{"Id":"u","Name":"Viewer"},"AccessToken":"private"}"#))
        }
        let a = try await client.signIn(server: server, username: "Viewer", password: "password")
        XCTAssertEqual(a.deviceID, "install-device")
        let pending = try await client.initiateQuickConnect(server: server)
        let state = try await client.quickConnectStatus(server: server, secret: pending.secret)
        XCTAssertTrue(state.authenticated)
        let q = try await client.authenticateQuickConnect(server: server, secret: state.secret)
        XCTAssertEqual(q.deviceID, "install-device"); XCTAssertEqual(calls.count, 5)
    }
}

extension ClientTests {
    func testCustomHeadersFollowOnlyTheirOwnSecureOrigin() throws {
        let field = try CustomHeader.validate(name: "X-Example", value: "sample").get()
        let client = JellyfinClient(deviceID: "test", headers: ["https://a.example": [field]])
        func value(_ url: String) throws -> String? {
            let request = URLRequest(url: try XCTUnwrap(URL(string: url)))
            return client.addingHeaders(to: request).value(forHTTPHeaderField: field.name)
        }
        XCTAssertEqual(try value("https://a.example/Items"), "sample")
        XCTAssertNil(try value("https://a.example:8443/Items"))
        XCTAssertNil(try value("http://a.example/Items"))
        XCTAssertNil(try value("https://a.example.b.example/Items"))
    }

    func testStereoCeilingReachesVideoProfile() throws {
        let profile = AppleProfile.json(maxAudioChannels: 2)
        let streams = try XCTUnwrap(profile["TranscodingProfiles"] as? [[String: Any]])
        XCTAssertEqual(streams.first?["MaxAudioChannels"] as? String, "2")
    }
}
