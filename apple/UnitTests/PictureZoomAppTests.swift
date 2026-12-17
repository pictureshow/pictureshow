// SPDX-License-Identifier: MPL-2.0
// Copyright (c) Legitimate LLC.
import AVFoundation
import XCTest
import PictureshowCore
#if os(tvOS)
@testable import Pictureshow_tvOS
#else
@testable import Pictureshow_iOS
#endif

/// PLAY-63 in the app: the state that decides the zoom and the control, and the grey copy the watch reads.
@MainActor
final class PictureZoomAppTests: XCTestCase {
    private let tall: Float = 720.0 / 1280.0
    private let band = PictureBand(top: 0.34, bottom: 0.66)

    func testNoControlUntilABandIsFound() {
        var state = PictureZoomState()
        state.restart(frameAspect: tall)
        XCTAssertFalse(state.offered)
        XCTAssertFalse(state.zoomed)
        state.decide(nil)
        XCTAssertFalse(state.offered)
        state.toggle()
        XCTAssertFalse(state.zoomed, "a choice without a band zooms nothing")
        state.decide(band)
        XCTAssertTrue(state.offered)
    }

    func testTheViewersChoiceHoldsAgainstTheWatch() {
        var state = PictureZoomState()
        state.restart(frameAspect: tall)
        state.decide(band)
        XCTAssertTrue(state.zoomed)
        state.toggle()
        XCTAssertEqual(state.chosen, false)
        XCTAssertFalse(state.zoomed)
        state.decide(band)
        XCTAssertFalse(state.zoomed, "the watch can't undo Whole frame")
        state.toggle()
        state.decide(nil)
        XCTAssertTrue(state.zoomed, "nor Zoom to picture")
        XCTAssertTrue(state.offered, "the band stays after the watch lets go, so the control can zoom back in")
    }

    func testAQualityChangeKeepsTheBandAndChoiceButANewShapeStartsOver() {
        var state = PictureZoomState()
        state.restart(frameAspect: tall)
        state.decide(band)
        state.toggle()
        // A lower rendition rounds to even sizes: 404x720 instead of 720x1280.
        state.restart(frameAspect: 404.0 / 720.0)
        XCTAssertEqual(state.band, band)
        XCTAssertEqual(state.chosen, false)
        state.restart(frameAspect: 1080.0 / 1350.0)
        XCTAssertNil(state.band)
        XCTAssertFalse(state.offered)
    }

    /// A model watching an item of a tall shape, its subtitle tracks known to be off (as on a stream without any).
    private func watching(_ size: CGSize = CGSize(width: 720, height: 1280)) -> (PictureZoomModel, AVPlayerItem) {
        let model = PictureZoomModel()
        let item = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(item, viewing: "v1")
        model.legibleKnownForTests(showing: false)
        model.sizeChanged(size, of: item)
        return (model, item)
    }

    /// Burned-in subtitles pause the zoom; turning them off brings back the band and whichever choice the viewer made.
    func testBurnedInSubtitlesPauseTheZoomAndKeepTheChoice() {
        for choice in [false, true] {
            let (model, _) = watching()
            model.state.decide(band)
            if choice { model.toggle(); model.toggle() } else { model.toggle() }
            XCTAssertEqual(model.state.chosen, choice)
            model.setZoomable(false)
            XCTAssertFalse(model.offered)
            XCTAssertFalse(model.zoomed)
            XCTAssertNil(model.band)
            XCTAssertFalse(model.hasOutput, "nothing to watch while the server burns subtitles in")
            model.setZoomable(true)
            XCTAssertTrue(model.offered, "the control comes back with the subtitles off (chose \(choice))")
            XCTAssertEqual(model.zoomed, choice)
            XCTAssertEqual(model.band, band)
        }
    }

    /// A different shape after a choice drops the old band (it would crop the wrong rows) and watches again; the choice
    /// stays for the new band. A quality change's rounding keeps everything.
    func testShapeChangeAfterAChoiceDropsTheBandAndWatchesAgain() {
        let (model, item) = watching()
        model.state.decide(band)
        model.toggle(); model.toggle()
        XCTAssertTrue(model.zoomed)
        XCTAssertFalse(model.hasOutput, "a band and a choice: nothing left to learn")
        model.sizeChanged(CGSize(width: 404, height: 720), of: item)
        XCTAssertEqual(model.band, band)
        XCTAssertTrue(model.zoomed)
        model.sizeChanged(CGSize(width: 1080, height: 1350), of: item)
        XCTAssertNil(model.band)
        XCTAssertFalse(model.zoomed)
        XCTAssertFalse(model.offered)
        XCTAssertEqual(model.state.chosen, true)
        XCTAssertTrue(model.hasOutput, "the new shape is watched for its own band")
        model.playing = true
        XCTAssertTrue(model.sampling)
        model.state.decide(PictureBand(top: 0.2, bottom: 0.8))
        XCTAssertTrue(model.zoomed, "the viewer's Zoom to picture applies to the new band")
        model.stop()
        XCTAssertFalse(model.sampling)
        XCTAssertFalse(model.hasOutput)
    }

    /// A wide video never gets an output; a tall one only while frames can matter.
    func testOutputOnlyWhileFramesCanMatter() {
        let (wide, _) = watching(CGSize(width: 1920, height: 1080))
        wide.playing = true
        XCTAssertFalse(wide.hasOutput)
        XCTAssertFalse(wide.sampling)
        let (tall, _) = watching()
        XCTAssertTrue(tall.hasOutput)
        XCTAssertFalse(tall.sampling, "no copies while paused")
        tall.playing = true
        XCTAssertTrue(tall.sampling)
        tall.pictureInPicture = true
        XCTAssertFalse(tall.hasOutput)
        XCTAssertFalse(tall.sampling)
        tall.pictureInPicture = false
        tall.externalPlayback = true
        XCTAssertFalse(tall.hasOutput)
        tall.externalPlayback = false
        XCTAssertTrue(tall.sampling)
        tall.stop()
    }

    /// While the item's subtitle tracks are unknown AVFoundation may be drawing one, so the picture stays whole.
    func testUnknownSystemSubtitlesKeepThePictureWhole() {
        let model = PictureZoomModel()
        let item = AVPlayerItem(url: URL(fileURLWithPath: "/tmp/picture-zoom-test.mp4"))
        model.attach(item, viewing: "v1")
        model.sizeChanged(CGSize(width: 720, height: 1280), of: item)
        model.state.decide(band)
        XCTAssertTrue(model.state.zoomed)
        XCTAssertFalse(model.zoomed)
        XCTAssertFalse(model.offered)
        model.legibleKnownForTests(showing: false)
        XCTAssertTrue(model.zoomed)
        model.legibleKnownForTests(showing: true)
        XCTAssertFalse(model.zoomed)
        XCTAssertFalse(model.hasOutput)
        model.stop()
    }

    /// The copy averages the luma plane down to the watch's size; a wrong plane, stride or row mapping would leave the
    /// watch blind without any error.
    func testGreyCopyKeepsTheBarsAndThePicture() throws {
        var made: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey as String: [:]] as CFDictionary
        XCTAssertEqual(CVPixelBufferCreate(nil, 720, 1280, kCVPixelFormatType_420YpCbCr8BiPlanarFullRange, attributes, &made), kCVReturnSuccess)
        let buffer = try XCTUnwrap(made)
        CVPixelBufferLockBaseAddress(buffer, [])
        let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        let luma = try XCTUnwrap(CVPixelBufferGetBaseAddressOfPlane(buffer, 0)).assumingMemoryBound(to: UInt8.self)
        for y in 0..<1280 {
            for x in 0..<720 { luma[y * stride + x] = (437..<842).contains(y) ? (x < 360 ? 200 : 100) : 0 }
        }
        CVPixelBufferUnlockBaseAddress(buffer, [])

        let rows = PictureBandRules.sampleHeight(frameAspect: tall)
        let frame = try XCTUnwrap(PictureZoomModel.luma(buffer, width: PictureBandRules.sampleWidth, height: rows))
        XCTAssertEqual(frame.width, 72)
        XCTAssertEqual(frame.height, 128)
        XCTAssertEqual(frame[10, 10], 0)
        XCTAssertEqual(frame[10, 64], 200)
        XCTAssertEqual(frame[60, 64], 100)
        XCTAssertEqual(frame[10, 120], 0)
        // 437/1280 and 842/1280 of 128 rows: the edges land on rows 43 and 84.
        XCTAssertEqual(frame[0, 42], 0)
        XCTAssertEqual(frame[0, 45], 200)
        XCTAssertEqual(frame[0, 83], 200)
        XCTAssertEqual(frame[0, 85], 0)
    }

    private func buffer(width: Int, height: Int, format: OSType, fill: (Int, Int) -> UInt8) throws -> CVPixelBuffer {
        var made: CVPixelBuffer?
        let attributes = [kCVPixelBufferIOSurfacePropertiesKey as String: [:]] as CFDictionary
        XCTAssertEqual(CVPixelBufferCreate(nil, width, height, format, attributes, &made), kCVReturnSuccess)
        let buffer = try XCTUnwrap(made)
        CVPixelBufferLockBaseAddress(buffer, [])
        let stride = CVPixelBufferGetBytesPerRowOfPlane(buffer, 0)
        let luma = try XCTUnwrap(CVPixelBufferGetBaseAddressOfPlane(buffer, 0)).assumingMemoryBound(to: UInt8.self)
        for y in 0..<height { for x in 0..<width { luma[y * stride + x] = fill(x, y) } }
        CVPixelBufferUnlockBaseAddress(buffer, [])
        return buffer
    }

    /// A portrait recording stored on its side and turned by the track's transform reads the same as one stored upright:
    /// read raw, its bars would be columns and the watch would never see them.
    func testGreyCopyFollowsTheTracksRotation() throws {
        let upright: (Int, Int) -> UInt8 = { x, y in (437..<842).contains(y) ? (x < 360 ? 200 : 100) : 0 }
        let straight = try buffer(width: 720, height: 1280, format: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange, fill: upright)
        // Stored 1280 wide: stored (x, y) shows at (719 - y, x) after a quarter turn clockwise.
        let sideways = try buffer(width: 1280, height: 720, format: kCVPixelFormatType_420YpCbCr8BiPlanarFullRange) { x, y in upright(719 - y, x) }
        let turn = CGAffineTransform(a: 0, b: 1, c: -1, d: 0, tx: 720, ty: 0)
        let rows = PictureBandRules.sampleHeight(frameAspect: tall)
        let a = try XCTUnwrap(PictureZoomModel.luma(straight, width: PictureBandRules.sampleWidth, height: rows))
        let b = try XCTUnwrap(PictureZoomModel.luma(sideways, width: PictureBandRules.sampleWidth, height: rows, transform: turn))
        XCTAssertEqual(a.luma, b.luma)
        let raw = try XCTUnwrap(PictureZoomModel.luma(sideways, width: PictureBandRules.sampleWidth, height: rows))
        XCTAssertNotEqual(a.luma, raw.luma)
    }

    /// Video-range luma (16 black, 235 white) reads as full range; formats it can't read are refused, not misread.
    func testGreyCopyNormalisesVideoRangeAndRefusesOtherFormats() throws {
        let video = try buffer(width: 720, height: 1280, format: kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange) { _, y in y < 640 ? 16 : 235 }
        let frame = try XCTUnwrap(PictureZoomModel.luma(video, width: 72, height: 128))
        XCTAssertEqual(frame[5, 5], 0)
        XCTAssertEqual(frame[5, 120], 255)
        var bgra: CVPixelBuffer?
        CVPixelBufferCreate(nil, 720, 1280, kCVPixelFormatType_32BGRA, nil, &bgra)
        XCTAssertNil(PictureZoomModel.luma(try XCTUnwrap(bgra), width: 72, height: 128))
    }

    func testSubtitleAreaIsTheBandOnScreen() throws {
        // A 16:9 picture centred in a 9:16 frame on a 16:9 screen: the band fills it (2.5% past each edge).
        let wide = try XCTUnwrap(pictureZoomSubtitleArea(container: CGSize(width: 1920, height: 1080), videoSize: CGSize(width: 720, height: 1280),
                                                         band: PictureBand(top: 0.341796875, bottom: 0.658203125)))
        XCTAssertEqual(wide, CGRect(x: 0, y: 0, width: 1920, height: 1080))
        // On a phone held upright the band is a strip across the middle, and subtitles keep to it.
        let strip = try XCTUnwrap(pictureZoomSubtitleArea(container: CGSize(width: 390, height: 844), videoSize: CGSize(width: 720, height: 1280),
                                                          band: PictureBand(top: 0.341796875, bottom: 0.658203125)))
        XCTAssertEqual(strip.minX, 0)
        XCTAssertEqual(strip.width, 390)
        XCTAssertEqual(strip.midY, 422, accuracy: 1)
        XCTAssertLessThan(strip.height, 240)
        XCTAssertNil(pictureZoomSubtitleArea(container: CGSize(width: 390, height: 844), videoSize: CGSize(width: 720, height: 1280), band: nil))
    }
}

/// A server that holds the title's metadata until the test lets it go, and records every other request.
private final class HeldItemProtocol: URLProtocol, @unchecked Sendable {
    nonisolated(unsafe) static var held: [HeldItemProtocol] = []
    nonisolated(unsafe) static var others: [String] = []
    static let lock = NSLock()

    override class func canInit(with request: URLRequest) -> Bool { true }
    override class func canonicalRequest(for request: URLRequest) -> URLRequest { request }
    override func startLoading() {
        let path = request.url?.path ?? ""
        Self.lock.lock()
        defer { Self.lock.unlock() }
        if path.hasSuffix("/Items/i1") { Self.held.append(self); return }
        Self.others.append(path)
        client?.urlProtocol(self, didReceive: HTTPURLResponse(url: request.url!, statusCode: 404, httpVersion: nil, headerFields: nil)!, cacheStoragePolicy: .notAllowed)
        client?.urlProtocolDidFinishLoading(self)
    }
    override func stopLoading() {}

    static var heldCount: Int { lock.lock(); defer { lock.unlock() }; return held.count }
    static var otherPaths: [String] { lock.lock(); defer { lock.unlock() }; return others }

    static func release() {
        lock.lock()
        let waiting = held
        held = []
        lock.unlock()
        let body = Data(#"{"Id":"i1","Name":"A Tall Clip","Type":"MusicVideo","MediaSources":[]}"#.utf8)
        for protocolInstance in waiting {
            let response = HTTPURLResponse(url: protocolInstance.request.url!, statusCode: 200, httpVersion: nil, headerFields: ["Content-Type": "application/json"])!
            protocolInstance.client?.urlProtocol(protocolInstance, didReceive: response, cacheStoragePolicy: .notAllowed)
            protocolInstance.client?.urlProtocol(protocolInstance, didLoad: body)
            protocolInstance.client?.urlProtocolDidFinishLoading(protocolInstance)
        }
    }
}

@MainActor
final class PlaybackDismissedWhileLoadingTests: XCTestCase {
    private final class MemoryKeychain: KeychainBackend {
        var stored: Data?
        func read(service: String) -> (Data?, OSStatus) { (stored, stored == nil ? errSecItemNotFound : errSecSuccess) }
        func write(_ data: Data, service: String) -> OSStatus { stored = data; return errSecSuccess }
        func delete(service: String) { stored = nil }
    }

    /// Dismissed while the server is still answering for the title: when the answer arrives, no stream is negotiated,
    /// no item opens and no frame watch starts.
    func testDismissBeforeTheFirstItemOpensNothing() async throws {
        let suite = "app.pictureshow.tests.\(UUID().uuidString)"
        let account = Account(server: Server(url: URL(string: "https://media.example.test")!, id: "srv"), userId: "0123456789abcdef0123456789abcdef",
                              username: "v", accessToken: "t", deviceID: "dev-zoom")
        let store = AccountStore(service: suite, fileURL: FileManager.default.temporaryDirectory.appendingPathComponent("accounts-\(UUID().uuidString).json"),
                                 keychain: MemoryKeychain(), defaults: UserDefaults(suiteName: suite)!, isSimulator: true)
        try store.save(AccountSnapshot(servers: [account.server], accounts: [account], selected: account.key))
        let app = AppModel(store: store)
        app.socket.stop()
        let configuration = URLSessionConfiguration.ephemeral
        configuration.protocolClasses = [HeldItemProtocol.self]
        app.useClient(JellyfinClient(deviceID: "dev-zoom", session: URLSession(configuration: configuration)), for: account)

        let controller = PlaybackController(app: app, request: PlayerRequest(account: account, item: MediaItem(id: "i1", name: "A Tall Clip", runTimeTicks: 300_000_000), fromStart: true))
        let starting = Task { await controller.start() }
        for _ in 0..<100 where HeldItemProtocol.heldCount == 0 { try await Task.sleep(for: .milliseconds(20)) }
        XCTAssertEqual(HeldItemProtocol.heldCount, 1, "the title's metadata is on its way")
        controller.close()
        HeldItemProtocol.release()
        await starting.value

        XCTAssertFalse(HeldItemProtocol.otherPaths.contains { $0.contains("PlaybackInfo") }, "no stream negotiated after the viewing ended")
        XCTAssertNil(controller.error, "the late answer was decoded and then ignored")
        XCTAssertNil(controller.player.currentItem)
        XCTAssertFalse(controller.pictureZoom.hasOutput)
        XCTAssertFalse(controller.pictureZoom.sampling)
    }
}
