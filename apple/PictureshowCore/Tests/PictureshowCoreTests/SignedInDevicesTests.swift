// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import Foundation
import XCTest
@testable import PictureshowCore

/// Has the device "3", or doesn't, and says 400 to whatever it can't remove, as Jellyfin 12 does.
private final class DeviceServer: URLProtocol {
    static let lock = NSLock()
    static var stays = false
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let id = URLComponents(url: request.url!, resolvingAgainstBaseURL: false)?.queryItems?.first { $0.name == "id" }?.value
        let stays = Self.lock.withLock { Self.stays }
        let status = request.httpMethod == "DELETE" ? (id == "3" && !stays ? 204 : 400) : (id == "3" && stays ? 200 : 404)
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: status, httpVersion: "HTTP/1.1", headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocol(self, didLoad: Data("{}".utf8)); client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}
}

/// JOIN-10 and the list behind it, with rows as a Jellyfin writes them.
final class SignedInDevicesTests: XCTestCase {
    private func device(_ id: String, app: String = "Pictureshow", user: String = "sam") -> SignedInDevice { .init(id: id, name: id, app: app, user: user, lastHere: nil) }
    private let day: TimeInterval = 24 * 3600, start = Date(timeIntervalSince1970: 0)

    /// Most have no sign-in of their own for downloads.
    func testRemovingHoldsOnlyWhenItIsGone() async throws {
        let config = URLSessionConfiguration.ephemeral; config.protocolClasses = [DeviceServer.self]
        let client = JellyfinClient(deviceID: "here", session: URLSession(configuration: config))
        let account = Account(server: Server(url: URL(string: "https://media.example.test")!), userId: "viewer", username: "Sam", accessToken: "token", deviceID: "here")
        try await client.removeDevice(account: account, device("3"))
        DeviceServer.lock.withLock { DeviceServer.stays = true }
        do { try await client.removeDevice(account: account, device("3")); XCTFail("It is still there") } catch ClientError.server(400) {}
    }

    func testTheOwnerSeesEverybodysAndOthersOnlyTheirOwn() throws {
        let all = try SignedInDeviceRules.all(Data(#"{"Items":[{"Id":"a","Name":"Pixel 9","AppName":"Pictureshow","LastUserName":"Sam","DateLastActivity":"2026-12-24T18:00:00.1234567Z"},{"Id":"b","Name":"iPhone","CustomName":"Kim's phone","AppName":"Pictureshow","LastUserName":"Kim","DateLastActivity":"2026-12-25T18:00:00.0000000Z"},{"Name":"no id"}],"TotalRecordCount":3}"#.utf8))
        XCTAssertEqual(all.map(\.name), ["Kim's phone", "Pixel 9"], "Newest first, and the name its owner gave it")
        XCTAssertNotNil(all[1].lastHere)
        let own = try SignedInDeviceRules.lately(Data(#"[{"DeviceId":"a","DeviceName":"Pixel 9","Client":"Pictureshow","UserId":"0F-1","UserName":"Sam","LastActivityDate":"2026-12-24T18:00:00Z"},{"DeviceId":"a","DeviceName":"Pixel 9","Client":"Pictureshow","UserId":"0f1","UserName":"Sam","LastActivityDate":"2026-12-23T18:00:00Z"},{"DeviceId":"t","DeviceName":"TV","UserId":"other"},{"DeviceId":"u"}]"#.utf8), of: "0f1")
        XCTAssertEqual(own.map(\.id), ["a"])
    }

    func testALongListIsKnownWhole() {
        let list = SignedInDevices(owner: true, devices: (1...501).map { device("\($0)") })
        var known = KnownDevices.news(list, known: nil, here: "here", user: "Sam", now: start).known
        XCTAssertEqual(KnownDevices.news(list, known: known, here: "here", user: "Sam", now: start).new, [])
        known.add("last")
        let left = KnownDevices.news(.init(owner: true, devices: []), known: known, here: "here", user: "Sam", now: start).known.ids
        XCTAssertEqual(left.count, 500, "What is gone from the server isn't kept for ever")
        XCTAssertEqual(left.last, "last")
    }

    func testANameIsOneLine() throws {
        let all = try SignedInDeviceRules.all(Data(#"{"Items":[{"Id":"a","Name":"Pixel\n9 \u202Eis yours","AppName":"Pictureshow"},{"Id":"b","Name":" \u200B","AppName":"Pictureshow"}]}"#.utf8))
        XCTAssertEqual(Set(all.map(\.name)), ["Pixel9 is yours", "Pictureshow"])
    }

    func testTheWholeListIsAskedForOnceADay() {
        let first = KnownDevices.news(.init(owner: true, devices: [device("tv"), device("old")]), known: nil, here: "here", user: "sam", now: start).known
        XCTAssertFalse(first.wantsWhole(now: start + 24 * 3600 - 1))
        XCTAssertTrue(first.wantsWhole(now: start + 24 * 3600))
        let lately = KnownDevices.news(.init(owner: true, devices: [device("phone")]), known: first, here: "here", user: "sam", now: start + 24 * 3600, whole: false)
        XCTAssertEqual(lately.new.map(\.id), ["phone"])
        XCTAssertTrue(lately.known.wantsWhole(now: start + 24 * 3600))
    }

    func testRemovingADeviceTakesItsDownloadsAlong() throws {
        let key = offlineDownloadSetDevice(installationDeviceId: "phone", serverId: "s", userId: "0f1")
        func row(_ id: String, _ name: String, _ day: Int) -> String { #"{"Id":"\#(id)","Name":"\#(name)","AppName":"Pictureshow","LastUserName":"Sam","LastUserId":"0f1","DateLastActivity":"2026-12-\#(day)T18:00:00Z"}"# }
        let rows = [row("phone", "iPhone", 20), row("old", "iPhone", 21), row(key, "iPhone", 24), row("pixel", "Pixel 9", 22), row("pictureshow-dl-1", "Pixel 9", 19), row("pictureshow-dl-2", "TV", 18), row("tv", "TV", 17), row("tv2", "TV", 16)]
        let list = SignedInDeviceRules.withDownloads(try SignedInDeviceRules.all(Data(#"{"Items":[\#(rows.joined(separator: ","))]}"#.utf8)), on: Server(url: URL(string: "https://media.example.test")!, id: "s"))
        XCTAssertEqual(list.map(\.id), ["phone", "pixel", "old", "pictureshow-dl-1", "pictureshow-dl-2", "tv", "tv2"], "Newest first, a download counts as being here, and a namesake's stays its own")
        let news = KnownDevices.news(.init(owner: true, devices: list), known: .init(ids: ["phone", "pixel", "old", "tv", "tv2"], since: start, whole: start), here: "phone", user: "Sam", now: start)
        XCTAssertEqual(news.new, [], "Downloads aren't a new device")
    }

    func testTheOwnerIsAskedAboutTheirOwnNewDevicesOnly() {
        let first = KnownDevices.news(.init(owner: true, devices: [device("tv"), device("here")]), known: nil, here: "here", user: "Sam", now: start)
        XCTAssertEqual(first.new, [], "The first look asks about nobody")
        let then = SignedInDevices(owner: true, devices: [device("phone"), device("web", app: "Jellyfin Web"), device("theirs", user: "kim"), device("tv"), device("here")])
        let second = KnownDevices.news(then, known: first.known, here: "here", user: "Sam", now: start + day)
        XCTAssertEqual(second.new.map(\.id), ["phone"])
        XCTAssertEqual(KnownDevices.news(then, known: second.known, here: "here", user: "Sam", now: start + day).new, second.new, "Until it was answered")
        var known = second.known
        known.add("phone")
        XCTAssertEqual(KnownDevices.news(then, known: known, here: "here", user: "Sam", now: start + day).new, [])
    }

    func testEverybodyElsesDeviceLearnsForAMonth() {
        let known = KnownDevices.news(.init(owner: false, devices: []), known: nil, here: "here", user: "sam", now: start, whole: false).known
        let later = KnownDevices.news(.init(owner: false, devices: [device("old")]), known: known, here: "here", user: "sam", now: start + 29 * day, whole: false)
        XCTAssertEqual(later.new, [])
        let after = KnownDevices.news(.init(owner: false, devices: [device("new"), device("old")]), known: later.known, here: "here", user: "sam", now: start + 31 * day, whole: false)
        XCTAssertEqual(after.new.map(\.id), ["new"])
    }

    func testTheFirstWholeListAsksAboutNobodyHoweverLateItComes() {
        let known = KnownDevices.news(.init(owner: true, devices: [device("tv")]), known: nil, here: "here", user: "sam", now: start, whole: false).known
        let whole = KnownDevices.news(.init(owner: true, devices: [device("old"), device("tv")]), known: known, here: "here", user: "sam", now: start + 40 * day)
        XCTAssertEqual(whole.new, [])
        let lately = KnownDevices.news(.init(owner: true, devices: [device("new")]), known: whole.known, here: "here", user: "sam", now: start + 40 * day, whole: false)
        XCTAssertEqual(lately.new.map(\.id), ["new"])
    }
}
