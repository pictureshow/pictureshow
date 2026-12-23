// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import Network
import PictureshowCore
import XCTest
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

/// AUTH-21: a server behind a proxy that asks for a header gets it with every playlist, segment, file and download, and
/// no other host ever does. The system makes these requests itself, so a real listener records what arrives.
final class MediaHeaderTests: XCTestCase {
    final class Listener: @unchecked Sendable {
        private let listener = try! NWListener(using: .tcp, on: .any)
        private let lock = NSLock()
        private var requests: [(path: String, header: String?)] = []
        let answer: @Sendable (String) -> (type: String, status: String, extra: String, body: String)
        var port: UInt16 { listener.port!.rawValue }
        var seen: [(path: String, header: String?)] { lock.lock(); defer { lock.unlock() }; return requests }

        init(_ answer: @escaping @Sendable (String) -> (type: String, status: String, extra: String, body: String)) { self.answer = answer }

        func start() async {
            await withCheckedContinuation { (ready: CheckedContinuation<Void, Never>) in
                listener.stateUpdateHandler = { if case .ready = $0 { ready.resume() } }
                listener.newConnectionHandler = { [weak self] connection in
                    connection.start(queue: .global())
                    self?.receive(connection, Data())
                }
                listener.start(queue: .global())
            }
        }
        func stop() { listener.cancel() }

        private func receive(_ connection: NWConnection, _ held: Data) {
            connection.receive(minimumIncompleteLength: 1, maximumLength: 65_536) { [weak self] data, _, done, _ in
                guard let self else { return }
                let all = held + (data ?? Data())
                guard let text = String(data: all, encoding: .utf8), text.contains("\r\n\r\n") else {
                    if done { connection.cancel() } else { self.receive(connection, all) }
                    return
                }
                let lines = text.components(separatedBy: "\r\n")
                let path = lines[0].split(separator: " ").dropFirst().first.map(String.init) ?? ""
                let header = lines.first { $0.lowercased().hasPrefix("x-proxy-key:") }?.split(separator: ":", maxSplits: 1).last.map { $0.trimmingCharacters(in: .whitespaces) }
                self.lock.lock(); self.requests.append((path, header)); self.lock.unlock()
                let reply = self.answer(path)
                let head = "HTTP/1.1 \(reply.status)\r\nContent-Type: \(reply.type)\r\nContent-Length: \(reply.body.utf8.count)\r\n\(reply.extra)Connection: close\r\n\r\n"
                connection.send(content: Data((head + reply.body).utf8), completion: .contentProcessed { _ in connection.cancel() })
            }
        }
    }

    private let fields = ["X-Proxy-Key": "let-me-in"]

    private func waitFor(_ seconds: Double = 12, _ ready: () -> Bool) async {
        let end = Date().addingTimeInterval(seconds)
        while !ready(), Date() < end { try? await Task.sleep(for: .milliseconds(100)) }
    }

    @MainActor func testTheSystemPlayerSendsThemWithPlaylistsSegmentsAndFiles() async throws {
        let elsewhere = Listener { _ in ("video/mp2t", "404 Not Found", "", "") }
        await elsewhere.start()
        let other = elsewhere.port
        let server = Listener { path in
            switch path {
            case "/master.m3u8": return ("application/vnd.apple.mpegurl", "200 OK", "", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nmain.m3u8\n")
            case "/main.m3u8": return ("application/vnd.apple.mpegurl", "200 OK", "", "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-PLAYLIST-TYPE:VOD\n#EXTINF:4,\n0.ts\n#EXTINF:4,\n1.ts\n#EXT-X-ENDLIST\n")
            case "/moved.mp4": return ("text/plain", "302 Found", "Location: http://127.0.0.1:\(other)/stolen.mp4\r\n", "")
            default: return ("video/mp2t", "404 Not Found", "", "")
            }
        }
        await server.start()
        defer { server.stop(); elsewhere.stop() }
        let base = "http://127.0.0.1:\(server.port)"
        let player = AVPlayer()
        for path in ["/master.m3u8", "/film.mp4", "/moved.mp4"] {
            let asked = URL(string: base + path)!, place = try await MediaRequests.settled(asked, fields: fields)
            player.replaceCurrentItem(with: AVPlayerItem(asset: MediaRequests.asset(place, fields: ServerURLs.isSameOrigin(asked, place) ? fields : [:])))
            player.play()
            await waitFor { server.seen.contains { $0.path == (path == "/master.m3u8" ? "/0.ts" : path) } }
        }
        await waitFor(4) { !elsewhere.seen.isEmpty }
        player.replaceCurrentItem(with: nil)
        for path in ["/master.m3u8", "/main.m3u8", "/0.ts", "/film.mp4", "/moved.mp4"] {
            let asked = server.seen.filter { $0.path == path }
            XCTAssertFalse(asked.isEmpty, "\(path) was never asked for")
            XCTAssertTrue(asked.allSatisfy { $0.header == "let-me-in" }, "\(path) went without the header")
        }
        XCTAssertFalse(elsewhere.seen.isEmpty, "a film the server keeps elsewhere still opens")
        XCTAssertTrue(elsewhere.seen.allSatisfy { $0.header == nil }, "another host was given the header")
    }

    /// The headers go with every request of an asset, so a server that sends single segments to another host would have
    /// them passed on there. The first half shows the system player doing it, which is why the second half is needed.
    @MainActor func testAStreamWhosePiecesAreElsewhereIsNotOpenedWithThem() async throws {
        let elsewhere = Listener { _ in ("video/mp2t", "404 Not Found", "", "") }
        await elsewhere.start()
        let other = elsewhere.port
        let server = Listener { path in
            let list = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-PLAYLIST-TYPE:VOD\n"
            switch path {
            case "/moved/master.m3u8", "/late/master.m3u8", "/listed/master.m3u8", "/home/master.m3u8":
                return ("application/vnd.apple.mpegurl", "200 OK", "", "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=800000\nmain.m3u8\n")
            case "/moved/main.m3u8": return ("application/vnd.apple.mpegurl", "200 OK", "", list + "#EXTINF:4,\ngone.ts\n#EXTINF:4,\ngone.ts\n#EXT-X-ENDLIST\n")
            case "/late/main.m3u8": return ("application/vnd.apple.mpegurl", "200 OK", "", list + "#EXTINF:4,\n0.ts\n#EXTINF:4,\ngone.ts\n#EXT-X-ENDLIST\n")
            case "/listed/main.m3u8": return ("application/vnd.apple.mpegurl", "200 OK", "", list + "#EXTINF:4,\n0.ts\n#EXTINF:4,\nhttp://127.0.0.1:\(other)/1.ts\n#EXT-X-ENDLIST\n")
            case "/home/main.m3u8": return ("application/vnd.apple.mpegurl", "200 OK", "", list + "#EXTINF:4,\n0.ts\n#EXTINF:4,\n1.ts\n#EXT-X-ENDLIST\n")
            case let path where path.hasSuffix("/gone.ts"): return ("text/plain", "302 Found", "Location: http://127.0.0.1:\(other)/gone.ts\r\n", "")
            default: return ("video/mp2t", "200 OK", "", "x")
            }
        }
        await server.start()
        defer { server.stop(); elsewhere.stop() }
        func url(_ path: String) -> URL { URL(string: "http://127.0.0.1:\(server.port)\(path)/master.m3u8")! }

        let player = AVPlayer(playerItem: AVPlayerItem(asset: MediaRequests.asset(url("/moved"), fields: fields)))
        player.play()
        await waitFor { !elsewhere.seen.isEmpty }
        player.replaceCurrentItem(with: nil)
        XCTAssertEqual(elsewhere.seen.first?.header, "let-me-in", "the system player no longer passes them on: this check can go")

        try await Task.sleep(for: .milliseconds(500))
        let before = elsewhere.seen.count
        for (path, second) in [("/moved", 0.0), ("/late", 5.0), ("/listed", 0.0)] {
            do {
                _ = try await MediaRequests.settled(url(path), at: second, fields: fields)
                XCTFail("\(path) would be opened with the headers")
            } catch { XCTAssertEqual(error as? ClientError, .unsafeStreamURL) }
        }
        let home = try await MediaRequests.settled(url("/home"), at: 5, fields: fields)
        XCTAssertEqual(home, url("/home"))
        XCTAssertTrue(server.seen.contains { $0.path == "/home/1.ts" }, "the piece playback starts with is the one that is asked")
        XCTAssertEqual(elsewhere.seen.count, before, "the other host isn't asked at all")
    }

    func testOnlyTheServersOwnSecureOriginGetsThem() throws {
        let saved = ["https://media.example.test": [try CustomHeader.validate(name: "X-Proxy-Key", value: "let-me-in").get()]]
        func fields(_ url: String) -> [String: String] { ServerHeaders.fields(for: URL(string: url)!, byOrigin: saved) }
        XCTAssertEqual(fields("https://media.example.test/Videos/1/stream.mp4"), ["X-Proxy-Key": "let-me-in"])
        XCTAssertEqual(fields("https://media.example.test:8443/Videos/1/stream.mp4"), [:])
        XCTAssertEqual(fields("http://media.example.test/Videos/1/stream.mp4"), [:])
        XCTAssertEqual(fields("https://elsewhere.example.test/Videos/1/stream.mp4"), [:])
    }

    /// A download's own request, and what it carries when the server sends it to another host.
    func testADownloadRequestCarriesThem() {
        let request = MediaRequests.adding(URLRequest(url: URL(string: "https://media.example.test/Items/1/Download")!), fields: fields)
        XCTAssertEqual(request.value(forHTTPHeaderField: "X-Proxy-Key"), "let-me-in")
    }

    func testHomeIsDecidedByWhereTheNameLeads() async {
        XCTAssertTrue(PlaybackNetwork.localAddress([192, 168, 1, 20]))
        XCTAssertTrue(PlaybackNetwork.localAddress([172, 31, 0, 1]))
        XCTAssertFalse(PlaybackNetwork.localAddress([172, 32, 0, 1]))
        XCTAssertFalse(PlaybackNetwork.localAddress([203, 0, 113, 9]))
        XCTAssertTrue(PlaybackNetwork.localAddress([0xfe, 0x80] + Array(repeating: 0, count: 13) + [1]))
        XCTAssertTrue(PlaybackNetwork.localAddress([0xfd, 0x12] + Array(repeating: 0, count: 14)))
        XCTAssertFalse(PlaybackNetwork.localAddress([0x20, 0x01, 0x0d, 0xb8] + Array(repeating: 0, count: 12)))
        XCTAssertTrue(PlaybackNetwork.localAddress(Array(repeating: 0, count: 10) + [255, 255, 10, 0, 0, 2]))
        let home = await MediaRequests.onThisNetwork(URL(string: "http://localhost:8096")!)
        XCTAssertEqual(home, true)
        let nowhere = await MediaRequests.onThisNetwork(URL(string: "https://no-such-name.invalid")!)
        XCTAssertNil(nowhere, "a name that leads nowhere says nothing about the way there")
    }
}
