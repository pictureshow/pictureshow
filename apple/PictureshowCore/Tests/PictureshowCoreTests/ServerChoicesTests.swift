// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import XCTest
@testable import PictureshowCore

/// The server as it is: the whole document is replaced by whichever write reaches it last.
private final class SettingsServer: URLProtocol {
    static let lock = NSLock()
    static var kept: [String: Any] = [:]
    /// How long the next save takes to arrive.
    static var delay = 0.0
    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let sent = body(), wait = Self.lock.withLock { defer { if sent != nil { Self.delay = 0 } }; return sent == nil ? 0 : Self.delay }
        DispatchQueue.global().asyncAfter(deadline: .now() + wait) { [self] in
            let answer: Data = Self.lock.withLock {
                if let sent { Self.kept = sent; return Data() }
                return try! JSONSerialization.data(withJSONObject: ["Id": "viewer", "Configuration": Self.kept])
            }
            client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: sent == nil ? 200 : 204, httpVersion: "HTTP/1.1", headerFields: ["Content-Type": "application/json"])!, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: answer); client?.urlProtocolDidFinishLoading(self)
        }
    }
    override func stopLoading() {}
    private func body() -> [String: Any]? {
        guard request.httpMethod == "POST" else { return nil }
        var data = request.httpBody ?? Data()
        if let stream = request.httpBodyStream {
            stream.open(); defer { stream.close() }
            var buffer = [UInt8](repeating: 0, count: 4096)
            while true { let count = stream.read(&buffer, maxLength: buffer.count); if count <= 0 { break }; data.append(contentsOf: buffer[..<count]) }
        }
        return (try? JSONSerialization.jsonObject(with: data)) as? [String: Any]
    }
}

final class ServerChoicesTests: XCTestCase {
    private let account = Account(server: Server(url: URL(string: "https://media.example.test")!), userId: "viewer", username: "Sam", accessToken: "token", deviceID: "phone")
    private var client: JellyfinClient {
        let c = URLSessionConfiguration.ephemeral; c.protocolClasses = [SettingsServer.self]
        return JellyfinClient(deviceID: "phone", session: URLSession(configuration: c))
    }
    private func kept(_ field: String) -> String? { SettingsServer.lock.withLock { SettingsServer.kept[field] as? String } }

    func testAChoiceStillBeingSavedSurvivesTheNextOne() async throws {
        SettingsServer.kept = ["AudioLanguagePreference": "eng", "SubtitleLanguagePreference": "eng"]
        SettingsServer.delay = 0.3
        let choices = ServerChoices(), client = self.client, account = self.account
        let left = Task { try await choices.change(client, account: account) { try? $0.withPreference("AudioLanguagePreference", value: "jpn") } }
        try await Task.sleep(for: .milliseconds(100))
        let opened = try await choices.read(client, account: account)
        XCTAssertEqual(opened.audioLanguage, "jpn", "the next page shows what was saved")
        _ = try await choices.change(client, account: account) { try? $0.withPreference("SubtitleLanguagePreference", value: "fra") }
        _ = try await left.value
        XCTAssertEqual(kept("AudioLanguagePreference"), "jpn")
        XCTAssertEqual(kept("SubtitleLanguagePreference"), "fra")
    }

    func testAChoiceMadeElsewhereMeanwhileIsKept() async throws {
        SettingsServer.kept = ["AudioLanguagePreference": "eng", "SubtitleLanguagePreference": "eng"]
        let choices = ServerChoices(), client = self.client, account = self.account
        _ = try await choices.read(client, account: account)
        SettingsServer.lock.withLock { SettingsServer.kept["AudioLanguagePreference"] = "deu" }
        let saved = try await choices.change(client, account: account) { try? $0.withPreference("SubtitleLanguagePreference", value: "spa") }
        XCTAssertEqual(kept("AudioLanguagePreference"), "deu")
        XCTAssertEqual(saved.audioLanguage, "deu", "the page shows it too")
        XCTAssertEqual(kept("SubtitleLanguagePreference"), "spa")
    }
}
