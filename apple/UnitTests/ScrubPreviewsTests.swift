// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
#if os(tvOS)
import AVFoundation
import PictureshowCore
import UIKit
import XCTest
@testable import Pictureshow_tvOS

/// A film the server converts gets its scrubber pictures through here before it starts, so a fault in this step takes
/// the film with it. These go in where the player does and read back what the player would.
final class ScrubPreviewsTests: XCTestCase {
    private static let colours: [UIColor] = [.red, .green, .blue, .white, .red]

    /// The server's preview sheets: two pictures across, two down, each one flat colour.
    private final class Sheets: URLProtocol {
        override class func canInit(with request: URLRequest) -> Bool { true }
        override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
        override func startLoading() {
            let sheet = Int(request.url!.deletingPathExtension().lastPathComponent) ?? 0
            let format = UIGraphicsImageRendererFormat(); format.scale = 1
            let data = UIGraphicsImageRenderer(size: CGSize(width: 640, height: 270), format: format).jpegData(withCompressionQuality: 0.95) { context in
                for index in 0..<4 where sheet * 4 + index < ScrubPreviewsTests.colours.count {
                    ScrubPreviewsTests.colours[sheet * 4 + index].setFill()
                    context.fill(CGRect(x: index % 2 * 320, y: index / 2 * 135, width: 320, height: 135))
                }
            }
            client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: 200, httpVersion: nil, headerFields: ["Content-Length": "\(data.count)"])!, cacheStoragePolicy: .notAllowed)
            client?.urlProtocol(self, didLoad: data)
            client?.urlProtocolDidFinishLoading(self)
        }
        override func stopLoading() {}
    }

    private func previews(_ server: MediaHeaderTests.Listener, film: String) throws -> ScrubPreviews {
        let account = Account(server: Server(url: URL(string: "https://media.example.test")!), userId: UUID().uuidString, username: "Viewer", accessToken: "token", deviceID: "device")
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [Sheets.self]
        // An odd height, as a wide film's sheets have: the encoder takes even ones only.
        let info = try JSONDecoder().decode(TrickplayInfo.self, from: Data(#"{"Width":320,"Height":135,"TileWidth":2,"TileHeight":2,"ThumbnailCount":5,"Interval":10000}"#.utf8))
        return ScrubPreviews(master: try XCTUnwrap(URL(string: "http://127.0.0.1:\(server.port)/videos/\(film)/master.m3u8?a=1")),
                             pictures: .init(item: MediaItem(id: film, type: "Movie"), source: film, info: info, seconds: 48, account: account,
                                             client: JellyfinClient(deviceID: "device", session: URLSession(configuration: configuration))))
    }

    func testAConvertedFilmStartsWithAPictureForEveryPlaceInIt() async throws {
        let server = MediaHeaderTests.Listener { path in
            path.hasPrefix("/videos/film/master.m3u8") ? ("application/vnd.apple.mpegurl", "200 OK", "", "#EXTM3U\r\n#EXT-X-STREAM-INF:BANDWIDTH=800000,CODECS=\"avc1.640028,mp4a.40.2\"\r\nmain.m3u8?a=1&b=2\r\n")
                : ("text/plain", "404 Not Found", "", "")
        }
        await server.start()
        defer { server.stop() }
        let previews = try previews(server, film: "film")
        // A busy test machine takes longer over the first picture than a viewer would wait.
        let ready = await previews.start(within: 30)
        XCTAssertTrue(ready)
        defer { previews.stop() }
        let address = try XCTUnwrap(previews.address)

        let master = try await text(address)
        XCTAssertTrue(master.contains("\nhttp://127.0.0.1:\(server.port)/videos/film/main.m3u8?a=1&b=2"), master)
        XCTAssertTrue(master.contains("#EXT-X-I-FRAME-STREAM-INF"), master)
        let frames = address.deletingLastPathComponent()
        let list = try await text(frames.appendingPathComponent("frames.m3u8"))
        XCTAssertEqual(list.components(separatedBy: ".m4s").count - 1, 5, list)
        XCTAssertTrue(list.contains("#EXTINF:8.000,\n4.m4s"), list)

        let header = try await data(frames.appendingPathComponent("init.mp4"))
        // Forwards, back again, and into the second sheet, as a thumb moves.
        for index in [2, 0, 1, 4] {
            let frame = try await data(frames.appendingPathComponent("\(index).m4s"))
            // The time box: its name, a version and flags, then eight bytes of milliseconds. A lone frame far from the start
            // reads as 0 through AVAssetReader, so the time is read here.
            let clock = try XCTUnwrap(frame.range(of: Data("tfdt".utf8))).upperBound + 4
            XCTAssertEqual(frame[clock..<clock + 8].reduce(0) { $0 << 8 | Int($1) }, index * 10_000)
            try await check(header + frame, at: Double(index) * 10, shows: Self.colours[index])
        }
        let (_, stranger) = try await URLSession.shared.data(from: URL(string: "http://127.0.0.1:\(address.port ?? 0)/guess/master.m3u8")!)
        XCTAssertEqual((stranger as? HTTPURLResponse)?.statusCode, 404)
    }

    /// No playlist to add to: the film opens at the server's own address, without pictures.
    func testAFilmStillOpensWhenTheServersPlaylistCannotBeRead() async throws {
        let server = MediaHeaderTests.Listener { _ in ("text/plain", "503 Service Unavailable", "", "") }
        await server.start()
        defer { server.stop() }
        let previews = try previews(server, film: "other")
        let ready = await previews.start()
        XCTAssertFalse(ready)
        XCTAssertNil(previews.address)
    }

    func testTheMasterKeepsTheServersStreamAndNamesTheFrames() throws {
        let master = "#EXTM3U\r\n#EXT-X-STREAM-INF:BANDWIDTH=8000000,CODECS=\"hvc1.1.6.L120\"\r\nmain.m3u8?a=1&b=2\r\n#EXT-X-IMAGE-STREAM-INF:BANDWIDTH=1,URI=\"Trickplay/320/tiles.m3u8\"\r\n"
        let base = try XCTUnwrap(URL(string: "https://media.example.test/base/videos/1/master.m3u8?x=y"))
        let named = try XCTUnwrap(ScrubPreviews.adding(to: master, base: base, codec: "avc1.4d400d", size: CGSize(width: 320, height: 134)))
        XCTAssertTrue(named.contains("\nhttps://media.example.test/base/videos/1/main.m3u8?a=1&b=2\n"), named)
        XCTAssertTrue(named.contains("#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=200000,CODECS=\"avc1.4d400d\",RESOLUTION=320x134,URI=\"frames.m3u8\""), named)
        XCTAssertFalse(named.contains("IMAGE-STREAM"), named)
        XCTAssertNil(ScrubPreviews.adding(to: "#EXTM3U\n#EXTINF:6,\n0.ts\n", base: base, codec: "avc1.4d400d", size: .zero))
    }

    private func data(_ url: URL) async throws -> Data {
        let (data, response) = try await URLSession.shared.data(from: url)
        XCTAssertEqual((response as? HTTPURLResponse)?.statusCode, 200, url.lastPathComponent)
        return data
    }
    private func text(_ url: URL) async throws -> String { String(decoding: try await data(url), as: UTF8.self) }

    /// The file holds one picture of that colour.
    private func check(_ film: Data, at seconds: Double, shows colour: UIColor) async throws {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("scrub-\(Int(seconds)).mp4")
        try film.write(to: file)
        defer { try? FileManager.default.removeItem(at: file) }
        let asset = AVURLAsset(url: file)
        let tracks = try await asset.loadTracks(withMediaType: .video)
        let track = try XCTUnwrap(tracks.first)
        let size = try await track.load(.naturalSize)
        XCTAssertEqual(size, CGSize(width: 320, height: 134))
        let reader = try AVAssetReader(asset: asset)
        let output = AVAssetReaderTrackOutput(track: track, outputSettings: [kCVPixelBufferPixelFormatTypeKey as String: kCVPixelFormatType_32BGRA])
        reader.add(output)
        XCTAssertTrue(reader.startReading(), reader.error?.localizedDescription ?? "")
        let sample = try XCTUnwrap(output.copyNextSampleBuffer(), reader.error?.localizedDescription ?? "no picture")
        let picture = try XCTUnwrap(CMSampleBufferGetImageBuffer(sample))
        CVPixelBufferLockBaseAddress(picture, .readOnly)
        defer { CVPixelBufferUnlockBaseAddress(picture, .readOnly) }
        let middle = try XCTUnwrap(CVPixelBufferGetBaseAddress(picture)).advanced(by: 67 * CVPixelBufferGetBytesPerRow(picture) + 160 * 4).assumingMemoryBound(to: UInt8.self)
        var red: CGFloat = 0, green: CGFloat = 0, blue: CGFloat = 0
        colour.getRed(&red, green: &green, blue: &blue, alpha: nil)
        for (seen, meant) in [(middle[2], red), (middle[1], green), (middle[0], blue)] {
            XCTAssertEqual(CGFloat(seen) / 255, meant, accuracy: 0.25, "the picture at \(seconds) s")
        }
    }
}
#endif
