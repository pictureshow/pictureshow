// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import PictureshowCore
import XCTest
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

/// Answers every request with `status`; 0 is a server that is away.
private final class SignOutServer: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var status = 0
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func stopLoading() {}
    override func startLoading() {
        guard Self.status != 0 else { client?.urlProtocol(self, didFailWithError: URLError(.cannotConnectToHost)); return }
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: Self.status, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocolDidFinishLoading(self)
    }
}

/// AUTH-10: a token the server couldn't cancel stays owed until it has, for 30 days at most.
@MainActor final class OwedSignOutTests: XCTestCase {
    func testASignOutTheServerMissedIsOwedUntilItHearsOfIt() async throws {
        let server = Server(url: URL(string: "https://192.0.2.1")!, id: "srv"), start = Date()
        let viewer = Account(server: server, userId: "u1", username: "Sam", accessToken: "invented", deviceID: "d1")
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [SignOutServer.self]
        let client = JellyfinClient(deviceID: "d1", session: URLSession(configuration: configuration))
        let suite = "app.pictureshow.tests.\(UUID().uuidString)"
        let store = AccountStore(service: suite, fileURL: FileManager.default.temporaryDirectory.appending(path: "accounts-\(UUID().uuidString).json"),
                                 defaults: UserDefaults(suiteName: suite)!, isSimulator: true)
        // What earlier versions saved has no list of them.
        XCTAssertEqual(try JSONDecoder().decode(AccountSnapshot.self, from: Data(#"{"servers":[],"accounts":[]}"#.utf8)), AccountSnapshot())
        try store.save(AccountSnapshot(servers: [server], accounts: [viewer], selected: viewer.key))
        let app = AppModel(store: store)
        app.socket.stop()
        app.useClient(client, for: viewer)

        SignOutServer.status = 0
        app.signOut(viewer)
        app.forget(server)
        let owed = try XCTUnwrap(store.load().owed?.first, "It outlives the app and the server's card")
        XCTAssertEqual(store.load().owed?.count, 1)
        XCTAssertEqual(owed.account.accessToken, "invented"); XCTAssertEqual(owed.account.username, "")

        await app.ask(owed, client: client, now: start.addingTimeInterval(29 * 86_400))
        XCTAssertNotNil(store.load().owed)
        for (status, days) in [(204, 1.0), (401, 1.0), (0, 31.0)] {
            app.update(AccountBook.owe(owed, in: app.snapshot))
            SignOutServer.status = status
            await app.ask(owed, client: client, now: start.addingTimeInterval(days * 86_400))
            XCTAssertNil(store.load().owed, "status \(status) after \(days) days")
        }
        app.owing?.cancel()
    }
}
